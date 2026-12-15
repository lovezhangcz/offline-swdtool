package uts.sdk.modules.swdUsb;

import java.io.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static uts.sdk.modules.swdUsb.Firmware.u32;

public class ProtocolTest {
    private static int checks;
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("check " + (checks+1));
        checks++;
    }
    interface Task { void run() throws Exception; }
    static void fails(Task task, String reason) throws Exception {
        try { task.run(); }
        catch (IOException ex) {
            if (!ex.getMessage().contains(reason)) throw ex;
            checks++;
            return;
        }
        throw new AssertionError("Expected failure: " + reason);
    }
    static byte[] hex(String str) {
        byte[] b = new byte[str.length()/2];
        for (int i = 0; i < b.length; i++) b[i] = (byte)Integer.parseInt(str.substring(2*i,2*i+2),16);
        return b;
    }
    static Firmware parse(String name, byte[] bytes) throws Exception {
        return Firmware.read(name, new ByteArrayInputStream(bytes));
    }

    static class Device implements Protocol.Port {
        final Protocol protocol = new Protocol(this);
        int offset, pos, chunks, begin, end, total, trailer, cap = 200000, state;
        byte[] reply, saved;
        long load, crc;
        String fault = "";
        public void write(byte[] f) {
            int cmd = f[2] & 255;
            byte[] p = Arrays.copyOfRange(f, 5, f.length - 2);
            check(f[0] == (byte)170 && f[1] == 85 && (f[3]&255) + 256*(f[4]&255) == p.length);
            check(Protocol.crc16(f, 2, f.length-4) == ((f[f.length-2]&255) | (f[f.length-1]&255)<<8));
            byte[] response;
            switch (cmd) {
                case 1: response = "SWDPROG1".getBytes(US_ASCII); break;
                case 2:
                    response = Protocol.little(40).put((byte)end).putInt(total-trailer)
                        .putInt((int)crc ^ (fault.equals("verify") ? 1 : 0)).putInt((int)load)
                        .putInt(cap).put((byte)state).put((byte)0).putInt(256).putInt(-2)
                        .putInt(trailer == 68 ? 3 : -1).put((byte)trailer).putInt(1234).putInt(0).array();
                    break;
                case 0x21:
                    response = Protocol.little(27).put((byte)4).put((byte)2).putInt(0x08000108)
                        .putInt(0).putInt(0).putInt(123).putInt(0).putInt(9).put((byte)1).array();
                    break;
                case 0x10:
                    begin++;
                    total = (int)u32(p,0);
                    crc = u32(p,4);
                    load = u32(p,8);
                    trailer = (int)u32(p,12);
                    saved = new byte[total];
                    check(p.length <= 79 && p.length > 16);
                    response = new byte[0]; break;
                case 0x11:
                    chunks++;
                    check(offset == u32(p,0) && p.length == 4+Math.min(total-offset,508));
                    System.arraycopy(p,4,saved,offset,p.length-4);
                    offset += p.length-4;
                    response = Protocol.little(4).putInt(fault.equals("ack") ? offset-1 : offset).array();
                    break;
                case 0x12:
                    check(offset == total && Firmware.crc32(saved,total-trailer) == crc);
                    end++; response = new byte[0]; break;
                case 0x20:
                    check(end == 1);
                    response = new byte[0]; break;
                default: throw new AssertionError("unexpected command " + cmd);
            }
            byte[] pl = new byte[response.length+1];
            System.arraycopy(response, 0, pl, 1, response.length);
            if (fault.equals("reject") && cmd == 0x12) pl[0] = 3;
            byte[] frame = Protocol.frame(cmd | 128, pl);
            if (fault.equals("crc")) frame[frame.length-1] ^= 1;
            reply = new byte[frame.length+3];
            reply[0] = (byte)170;
            System.arraycopy(frame,0,reply,3,frame.length);
            pos = 0;
            if (fault.equals("lost") && cmd == 0x11) pos = reply.length;
        }
        public int read(byte[] buf, int timeout) {
            int n = Math.min(3, reply.length-pos);
            System.arraycopy(reply,pos,buf,0,n);
            pos += n;
            return n;
        }
        void upload(Firmware f) throws IOException {
            protocol.upload(f, (done, length) -> check(done == offset && length == f.payload.length));
        }
    }

    public static void main(String[] args) throws Exception {
        check(Arrays.equals(Protocol.frame(1,new byte[0]), hex("aa55010000acfb")));
        check(Protocol.crc16("123456789".getBytes(US_ASCII),0,9) == 0x29b1);
        check(Firmware.crc32("123456789".getBytes(US_ASCII),9) == 0xcbf43926L);
        String ihx = ":020000040800F2\n:020010000102EB\n:0100150003E7\n:00000001FF\n";
        Firmware h = parse("x.IHX", ihx.getBytes(US_ASCII));
        check(h.load == 0x08000010L && Arrays.equals(h.payload,hex("0102ffffff03")));
        fails(() -> parse("test.hex",ihx.replace("EB","EA").getBytes(US_ASCII)), "校验和");
        fails(() -> parse("test.hex",ihx.substring(0,ihx.lastIndexOf(':')).getBytes(US_ASCII)), "结束");
        fails(() -> parse("test.hex",ihx.replace("0800F2","0000FA").getBytes(US_ASCII)), "地址");
        fails(() -> parse("test.bin",new byte[0]), "为空");
        fails(() -> parse("test.zip",new byte[10]), "请选择");
        // AESB v1 fixture generated independently with Node crypto and zlib.
        byte[] encrypted = hex("4145534201013000490000000040000800000000000000000000000000000000" +
            "08860c300000000000000000000000006958e844fc0597885931d3d1248cbf4f"+
            "6e0b5aa15b52e84325a76f76c085742c60842abdc5b5e2da64d38bf1c64f017b"+
            "67b34e0b235fa58fb7f662bdb9e5cab2257c8d5061bf5837865824f5bfcf7003");
        Firmware a = parse("生产.aesbin", encrypted);
        check(a.load == 0x08004000 && a.length == 5 && a.chip == 3 && a.crc == 0xb98934c0L);
        check(a.payload.length == 73 && a.payload[72] == 42);
        encrypted[32]++;
        fails(() -> parse("bad.aesbin",encrypted), "CRC32");
        Device d = new Device();
        d.protocol.ping();
        Protocol.Status s = d.protocol.status();
        check(s.state == 4 && s.result == 2 && s.error == 8 && s.progress == 123 && s.seq == 9 && s.online == 1);
        check(new Protocol.Status(new byte[22]).seq == -1 && new Protocol.Info(new byte[19]).count == -1);
        check(d.protocol.info().count == 4294967294L);
        d.upload(a);
        check(d.trailer == 68 && Arrays.equals(a.payload,d.saved) && d.load == a.load);
        Protocol.Info selected = d.protocol.info();
        d.protocol.program(selected);
        d.crc ^= 1;
        fails(() -> d.protocol.program(selected), "已更换");
        Device limited = new Device();
        limited.cap = 72;
        fails(() -> limited.upload(a), "容量");
        check(limited.begin == 0);
        Device busy = new Device();
        busy.state = 2;
        fails(() -> busy.upload(a), "正在烧录");
        check(busy.begin == 0);
        byte[] raw = new byte[1017];
        new Random(44).nextBytes(raw);
        Firmware f = parse("demo.bin", raw);
        Device good = new Device();
        good.upload(f);
        check(good.chunks == 3 && good.load == 0x08000000 && Arrays.equals(raw,good.saved));
        for (String[] pair : new String[][]{{"lost","USB"},{"crc","CRC16"},{"ack","偏移"},
                {"reject","CRC 校验失败"},{"verify","不一致"}}) {
            Device bad = new Device();
            bad.fault = pair[0];
            fails(() -> bad.upload(f), pair[1]);
            check(bad.begin <= 1);
            if (bad.fault.equals("lost") || bad.fault.equals("ack")) check(bad.chunks == 1 && bad.end == 0);
        }
        System.out.println("PASS - " + checks + " checks");
    }
}
