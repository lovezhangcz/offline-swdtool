package uts.sdk.modules.swdUsb;

import android.app.*;
import android.content.*;
import android.hardware.usb.*;
import android.os.SystemClock;
import android.util.Log;
import org.json.*;
import java.io.IOException;
import java.util.concurrent.*;

/** Single serial executor owns the USB connection. The UI only reads cached state. */
public final class SwdHost {
    static final SwdHost HOST = new SwdHost();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private Context context;
    private UsbManager manager;
    private UsbPort port;
    private String requested;
    private volatile long activeUntil;
    private long retryAt;
    // All fields below are guarded by this.
    private String connection = "正在查找烧录器", message = "", operation = "";
    private boolean connected, error, needsPermission;
    private Protocol.Info info;
    private Protocol.Status status;
    private int pid, revision, percent;
    private Firmware firmware;

    private SwdHost() {}

    public static String call(Activity activity, String action, String token) {
        return HOST.dispatch(activity, action, token);
    }

    private synchronized String dispatch(Activity activity, String action, String token) {
        if (context == null) {
            context = activity.getApplicationContext();
            manager = (UsbManager)context.getSystemService(Context.USB_SERVICE);
            worker.scheduleWithFixedDelay(this::poll, 0, 500, TimeUnit.MILLISECONDS);
        }
        activeUntil = SystemClock.elapsedRealtime() + 3000;
        if (action.equals("retry")) {
            worker.execute(() -> { requested = null; retryAt = 0; });
        } else if (action.equals("pick") && operation.isEmpty()) {
            activity.runOnUiThread(() -> activity.startActivity(new Intent(activity, PickActivity.class)));
        } else if (action.equals("upload") || action.equals("program")) {
            if (!token.equals(String.valueOf(revision)) || !connected || !operation.isEmpty() ||
                    status.state == 2 || info.state == 2) {
                notice("设备或文件已变化，请重新确认", true);
            } else if (action.equals("upload") ? firmware != null : info.valid) {
                operation = action;
                percent = 0;
                message = "";
                int expectedRevision = ++revision;
                Firmware selected = firmware;
                worker.execute(() -> runCommand(action, selected, expectedRevision));
            }
        }
        return snapshot();
    }

    synchronized boolean beginImport() {
        if (!operation.isEmpty()) return false;
        revision++;
        operation = "import";
        firmware = null;
        message = "";
        return true;
    }

    synchronized void finishImport(Firmware result, String problem) {
        firmware = result;
        operation = "";
        notice(result == null ? problem : "固件已载入，请核对后写入", result == null);
        revision++;
    }

    private synchronized void notice(String text, boolean failed) {
        message = text;
        error = failed;
    }

    private synchronized String snapshot() {
        try {
            JSONObject o = new JSONObject().put("link", connection).put("connected", connected)
                .put("permission", needsPermission).put("revision", String.valueOf(revision))
                .put("message", message).put("error", error).put("op", operation).put("percent", percent);
            if (firmware != null) {
                Firmware f = firmware;
                o.put("file", new JSONObject().put("name", f.name).put("length", f.length)
                    .put("size", f.payload.length).put("load", f.load).put("crc", f.crc).put("chip", f.chip));
            }
            if (connected) {
                o.put("pid", pid).put("valid", info.valid).put("capacity", info.capacity)
                    .put("length", info.length).put("load", info.load).put("crc", info.crc)
                    .put("count", info.count).put("chip", info.chip).put("version", info.version)
                    .put("state", status.state).put("result", status.result).put("code", status.error)
                    .put("progress", status.progress).put("seq", status.seq).put("online", status.online);
            }
            return o.toString();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private synchronized void offline(String reason, boolean permission) {
        if (port != null) { port.close(); port = null; }
        if (connected) revision++;
        connected = false;
        needsPermission = permission;
        connection = reason;
        info = null;
        status = null;
    }

    private void refresh() throws IOException {
        Protocol.Status s = port.link.status();
        Protocol.Info i = port.link.info();
        synchronized (this) {
            if (!connected || info.valid != i.valid || info.crc != i.crc || info.load != i.load ||
                    info.length != i.length || status.seq != s.seq) revision++;
            info = i;
            status = s;
            pid = port.pid;
            connected = true;
            needsPermission = false;
            connection = "USB 已连接";
        }
    }

    private void poll() {
        try {
            long now = SystemClock.elapsedRealtime();
            if (now > activeUntil) { offline("已暂停监测", false); return; }
            if (now < retryAt) return;
            if (manager == null) { offline("此手机不支持 USB Host", false); return; }
            UsbDevice found = null;
            boolean msc = false;
            for (UsbDevice d : manager.getDeviceList().values()) {
                if (d.getVendorId() != 0x0483) continue;
                int product = d.getProductId();
                if (product == 0x5741) msc = true;
                if (product != 0x5740 && product != 0x5742) continue;
                if (found != null) { offline("请只连接一台烧录器", false); return; }
                found = d;
            }
            if (found == null) {
                requested = null;
                offline(msc ? "仅检测到 U 盘模式，请切换至 CDC" : "请通过 OTG 连接烧录器", false);
                return;
            }
            String path = found.getDeviceName();
            if (port != null && !port.path.equals(path)) offline("设备已更换", false);
            if (!manager.hasPermission(found)) {
                offline("请允许访问 USB 设备", true);
                if (!path.equals(requested)) {
                    requested = path;
                    // Poll hasPermission directly. No exported receiver or mutable PendingIntent.
                    Intent reply = new Intent(context.getPackageName()+".SWD_USB").setPackage(context.getPackageName());
                    PendingIntent pending = PendingIntent.getBroadcast(context, 0, reply, PendingIntent.FLAG_IMMUTABLE);
                    manager.requestPermission(found, pending);
                }
                return;
            }
            requested = null;
            if (port == null) port = new UsbPort(manager, found);
            refresh();
        } catch (UsbPort.BootRecovered e) {
            // 设备停在 Boot 且已发 RUN: 等它重启应用并重新枚举再连
            offline("烧录器在 Boot 模式，正在切回应用固件", false);
            retryAt = SystemClock.elapsedRealtime() + 1500;
        } catch (Exception e) {
            Log.i("SWDUSB", "poll failed: " + detail(e));
            offline(detail(e) + "，正在重连", false);
            retryAt = SystemClock.elapsedRealtime() + 1000;
        }
    }

    private static String detail(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private void runCommand(String action, Firmware selected, int expectedRevision) {
        boolean upload = action.equals("upload");
        try {
            // A poll may have been in flight when the user accepted the dialog.
            synchronized (this) {
                if (port == null || revision != expectedRevision) {
                    notice("设备状态已变化，未发送指令，请重新确认", true);
                    return;
                }
            }
            if (upload) {
                port.link.upload(selected, (done, total) -> {
                    synchronized (this) { percent = done * 100 / total; }
                });
                synchronized (this) { revision++; }
                notice("离线镜像已写入，设备回读校验通过", false);
            } else {
                port.link.program(info);
                notice("已发送烧录指令，请查看目标板状态", false);
            }
            refresh();
        } catch (Exception e) {
            notice((upload ? "写入未确认，请检查设备镜像。 " : "烧录指令未确认。 ") + detail(e), true);
            offline("正在重新连接", false);
        } finally {
            synchronized (this) { operation = ""; }
        }
    }
}
