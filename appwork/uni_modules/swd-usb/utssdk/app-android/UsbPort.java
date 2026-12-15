package uts.sdk.modules.swdUsb;

import android.hardware.usb.*;
import android.util.Log;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class UsbPort implements Protocol.Port, AutoCloseable {
    private static final String TAG = "SWDUSB";
    /** Boot 收到任意字节就认为主机在线, 会一直停在 boot; 应用固件则忽略非帧字节。 */
    private static final int SETTLE_MS = 250;
    private static final int PING_TRIES = 3;

    final String path;
    final int pid;
    final Protocol link = new Protocol(this);
    private final UsbDeviceConnection usb;
    private UsbEndpoint in, out;
    private UsbInterface control, data;

    /** 设备停在 Boot: 已发 RUN, 需要重新枚举后再连。 */
    static final class BootRecovered extends IOException {
        BootRecovered() { super("烧录器在 Boot 模式，已发送 RUN"); }
    }

    UsbPort(UsbManager manager, UsbDevice device) throws IOException {
        path = device.getDeviceName();
        pid = device.getProductId();
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface iface = device.getInterface(i);
            if (iface.getInterfaceClass() == UsbConstants.USB_CLASS_COMM) control = iface;
            if (iface.getInterfaceClass() == UsbConstants.USB_CLASS_CDC_DATA) data = iface;
        }
        if (control == null || data == null) throw new IOException("未找到 CDC 控制或数据接口");
        for (int i = 0; i < data.getEndpointCount(); i++) {
            UsbEndpoint ep = data.getEndpoint(i);
            if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (ep.getDirection() == UsbConstants.USB_DIR_IN) in = ep;
            else out = ep;
        }
        if (in == null || out == null) throw new IOException("CDC 数据端点不完整");
        usb = manager.openDevice(device);
        if (usb == null) throw new IOException("无法打开 USB 设备");
        try {
            if (!usb.claimInterface(control, true) || !usb.claimInterface(data, true))
                throw new IOException("CDC 接口被占用");
            byte[] coding = {0, (byte)0xc2, 1, 0, 0, 0, 8}; // 115200 8N1
            int codingResult = usb.controlTransfer(0x21, 0x20, 0, control.getId(), coding, 7, 1500);
            int stateResult = usb.controlTransfer(0x21, 0x22, 3, control.getId(), null, 0, 1500);
            Log.i(TAG, "open " + path + " pid=" + Integer.toHexString(pid)
                    + " coding=" + codingResult + " dtr=" + stateResult);
            if (codingResult != 7 || stateResult < 0) throw new IOException("无法配置 USB CDC");
            handshake();
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    /**
     * 握手: 先给设备一点稳定时间, 再在同一个已打开的端口上重试 PING;
     * 仍无应答时按文本协议探测 Boot, 若在 Boot 就发 RUN 让它启动应用固件。
     */
    private void handshake() throws IOException {
        sleepMs(SETTLE_MS);
        IOException last = null;
        for (int attempt = 1; attempt <= PING_TRIES; attempt++) {
            drain(80);
            long started = System.currentTimeMillis();
            try {
                link.ping();
                Log.i(TAG, "ping ok, attempt=" + attempt
                        + " cost=" + (System.currentTimeMillis() - started) + "ms");
                return;
            } catch (IOException e) {
                last = e;
                Log.w(TAG, "ping failed, attempt=" + attempt + ": " + e.getMessage());
                sleepMs(120);
            }
        }
        if (!probeBoot()) throw last != null ? last : new IOException("设备未应答");
        Log.i(TAG, "device in boot, sending RUN");
        writeRaw("RUN\n".getBytes(StandardCharsets.US_ASCII));
        sleepMs(200);
        throw new BootRecovered();
    }

    /** Boot 的文本协议: 先清掉可能残留的半行, 再发 INFO。 */
    private boolean probeBoot() {
        try {
            drain(60);
            writeRaw("\n".getBytes(StandardCharsets.US_ASCII));
            sleepMs(30);
            drain(60);
            writeRaw("INFO\n".getBytes(StandardCharsets.US_ASCII));
            String reply = readLine(800);
            Log.i(TAG, "boot probe reply='" + reply + "'");
            return reply.startsWith("INFO");
        } catch (IOException e) {
            Log.w(TAG, "boot probe failed: " + e.getMessage());
            return false;
        }
    }

    private void drain(int quietMs) {
        byte[] tmp = new byte[64];
        while (read(tmp, quietMs) > 0) { }
    }

    private String readLine(int timeoutMs) {
        StringBuilder sb = new StringBuilder();
        byte[] tmp = new byte[64];
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (sb.length() < 128) {
            int left = (int)(deadline - System.currentTimeMillis());
            if (left <= 0) break;
            int n = read(tmp, left);
            if (n <= 0) break;
            for (int i = 0; i < n; i++) {
                char c = (char)(tmp[i] & 0xFF);
                if (c == '\n') return sb.toString().trim();
                if (c != '\r') sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    private void writeRaw(byte[] bytes) throws IOException {
        int n = usb.bulkTransfer(out, bytes, bytes.length, 1500);
        if (n != bytes.length) throw new IOException("USB 发送未完成");
    }

    private static void sleepMs(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    public void write(byte[] frame) throws IOException {
        int n = usb.bulkTransfer(out, frame, frame.length, 3000);
        if (n != frame.length) throw new IOException("USB 发送未完成");
    }
    public int read(byte[] dst, int timeoutMs) {
        return usb.bulkTransfer(in, dst, dst.length, timeoutMs);
    }
    public void close() { usb.close(); }
}