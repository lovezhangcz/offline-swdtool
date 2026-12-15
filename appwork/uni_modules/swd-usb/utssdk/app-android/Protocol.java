package uts.sdk.modules.swdUsb;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import static uts.sdk.modules.swdUsb.Firmware.u32;

/** One outstanding command at a time. Never replay a write after a lost reply. */
final class Protocol {
    interface Port {
        void write(byte[] frame) throws IOException;
        int read(byte[] dst, int timeoutMs) throws IOException;
    }
    interface Progress { void update(int done, int total); }
    private final Port port;

    Protocol(Port port) { this.port = port; }

    static int crc16(byte[] b, int start, int count) {
        int crc = 0xffff;
        for (int i = start; i < start + count; i++) {
            crc ^= (b[i] & 255) << 8;
            for (int bit = 0; bit < 8; bit++)
                crc = ((crc << 1) ^ ((crc & 0x8000) == 0 ? 0 : 0x1021)) & 0xffff;
        }
        return crc;
    }

    static ByteBuffer little(int len) {
        return ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN);
    }

    static byte[] frame(int cmd, byte[] data) {
        ByteBuffer b = little(7 + data.length);
        b.put((byte)0xaa).put((byte)0x55).put((byte)cmd).putShort((short)data.length).put(data);
        b.putShort((short)crc16(b.array(), 2, 3 + data.length));
        return b.array();
    }

    private byte[] request(int cmd, byte[] data, int timeout) throws IOException {
        port.write(frame(cmd, data));
        long deadline = System.nanoTime() + timeout * 1000000L;
        byte[] packet = new byte[64], buf = new byte[128];
        int size = 0;
        String id = String.format(Locale.ROOT, "命令 0x%02X", cmd);
        while (true) {
            int left = (int)((deadline - System.nanoTime()) / 1000000L);
            if (left <= 0) throw new IOException(id + " 无应答");
            int n = port.read(packet, left);
            if (n <= 0) throw new IOException(id + " 超时或 USB 已断开");
            System.arraycopy(packet, 0, buf, size, n);
            size += n;
            int pos = 0;
            while (size - pos >= 5) {
                int len = buf[pos+3] & 255;
                if ((buf[pos] & 255) != 0xaa || buf[pos+1] != 0x55 || buf[pos+4] != 0 ||
                        len < 1 || len > 57 || (buf[pos+2] & 255) != (cmd | 0x80)) {
                    pos++;
                    continue;
                }
                if (size - pos < len + 7) break;
                int end = pos + len + 5;
                if (crc16(buf, pos+2, len+3) != ((buf[end] & 255) | (buf[end+1] & 255) << 8))
                    throw new IOException(id + " 应答 CRC16 错误");
                int status = buf[pos+5] & 255;
                if (status != 0) {
                    String[] errors = {"", "参数错误", "Flash 写入失败", "CRC 校验失败", "设备状态不允许"};
                    throw new IOException(id + " " + (status < errors.length ? errors[status] : "错误 " + status));
                }
                return Arrays.copyOfRange(buf, pos+6, end);
            }
            System.arraycopy(buf, pos, buf, 0, size - pos);
            size -= pos;
        }
    }

    void ping() throws IOException {
        if (!Arrays.equals(request(1, new byte[0], 1500), "SWDPROG1".getBytes(StandardCharsets.US_ASCII)))
            throw new IOException("设备未运行 SWDPROG1 应用固件");
    }

    static final class Info {
        final boolean valid;
        final long length, crc, load, capacity, count, chip, trailer, version;
        final int state;
        Info(byte[] p) throws IOException {
            if (p.length < 19) throw new IOException("GET_INFO 应答过短");
            valid = p[0] != 0;
            length = valid ? u32(p, 1) : 0;
            crc = valid ? u32(p, 5) : 0;
            load = valid ? u32(p, 9) : 0;
            capacity = u32(p, 13);
            state = p[17] & 255;
            count = p.length >= 27 ? u32(p, 23) : -1;
            chip = valid && p.length >= 32 ? u32(p, 27) : -1;
            trailer = p.length >= 32 ? p[31] & 255 : -1;
            version = p.length >= 36 ? u32(p, 32) : -1;
        }
    }

    static final class Status {
        final int state, result, error, online;
        final long progress, seq;
        Status(byte[] p) throws IOException {
            if (p.length < 22) throw new IOException("GET_STATUS 应答过短");
            state = p[0] & 255;
            result = p[1] & 255;
            error = p[2] & 255;
            progress = u32(p, 14);
            seq = p.length >= 27 ? u32(p, 22) : -1;
            online = p.length >= 27 ? p[26] & 255 : -1;
        }
    }

    Info info() throws IOException { return new Info(request(2, new byte[0], 8000)); }
    Status status() throws IOException { return new Status(request(0x21, new byte[0], 8000)); }

    void program(Info expected) throws IOException {
        Info i = info();
        if (!i.valid || i.state == 2) throw new IOException("没有可用镜像或正在烧录");
        if (i.crc != expected.crc || i.load != expected.load || i.length != expected.length)
            throw new IOException("设备镜像已更换，请重新确认");
        request(0x20, new byte[0], 3000);
    }

    Info upload(Firmware fw, Progress progress) throws IOException {
        Info before = info();
        int total = fw.payload.length;
        if (before.state == 2) throw new IOException("正在烧录目标板");
        if (total > before.capacity) throw new IOException("镜像含尾部超过设备容量");
        if (fw.trailer > 0 && before.trailer < 0) throw new IOException("烧录器固件不支持专用文件尾部");
        byte[] name = fw.name.getBytes(StandardCharsets.US_ASCII);
        int size = Math.min(63, name.length);
        for (int i = 0; i < size; i++) if (name[i] == '?' || name[i] < 32) name[i] = '_';
        byte[] header = little(16 + size).putInt(total).putInt((int)fw.crc)
                .putInt((int)fw.load).putInt(fw.trailer).put(name, 0, size).array();
        progress.update(0, total);
        request(0x10, header, 6000);
        for (int off = 0; off < total;) {
            int n = Math.min(508, total - off);
            byte[] block = little(n+4).putInt(off).put(fw.payload, off, n).array();
            byte[] ack = request(0x11, block, 6000);
            off += n;
            if (ack.length < 4 || u32(ack, 0) != off) throw new IOException("设备确认偏移错误，期望 " + off);
            progress.update(off, total);
        }
        request(0x12, new byte[0], 8000);
        Info actual = info();
        if (!actual.valid || actual.length != fw.length || actual.crc != fw.crc ||
                actual.load != fw.load || (actual.trailer >= 0 && actual.trailer != fw.trailer) ||
                (fw.trailer != 0 && actual.chip != fw.chip))
            throw new IOException("回读的镜像信息不一致，请重新检查烧录器");
        return actual;
    }
}
