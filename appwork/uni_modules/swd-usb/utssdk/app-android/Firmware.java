package uts.sdk.modules.swdUsb;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.CRC32;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Offline image as accepted by host_tool/online_prog.py. All addresses and CRCs are unsigned. */
final class Firmware {
    static final int MAX_FILE = 8 * 1024 * 1024;
    static final int MAX_IMAGE = 2 * 1024 * 1024;
    final String name;
    final byte[] payload;
    final int length, trailer;
    final long load, crc, chip;

    private Firmware(String name, byte[] payload, long load, int trailer) throws IOException {
        this.name = name;
        this.payload = payload;
        this.trailer = trailer;
        this.length = payload.length - trailer;
        if (length <= 0 || length > MAX_IMAGE) throw new IOException("镜像为空或超过 2 MiB");
        if (load < 0x08000000L || load + length > 0x09000000L)
            throw new IOException("目标地址超出 0x08xxxxxx 范围");
        this.load = load;
        this.crc = crc32(payload, length);
        this.chip = trailer == 0 ? -1 : u32(payload, length);
    }

    static long u32(byte[] b, int p) {
        return (b[p] & 255L) | (b[p+1] & 255L) << 8 | (b[p+2] & 255L) << 16 | (b[p+3] & 255L) << 24;
    }

    static long crc32(byte[] bytes, int size) {
        CRC32 c = new CRC32();
        c.update(bytes, 0, size);
        return c.getValue();
    }

    static Firmware read(String name, InputStream input) throws Exception {
        if (name == null || name.length() > 512) throw new IOException("无法识别文件名，请先保存到手机");
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (!name.contains(".") || !Arrays.asList("bin", "hex", "ihx", "aesbin").contains(ext))
            throw new IOException("请选择 BIN、HEX、IHX 或 AESBIN 文件");
        if (input == null) throw new IOException("文件无法打开，请重新选择");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = input.read(buf)) != -1;) {
            if (out.size() + n > MAX_FILE) throw new IOException("源文件超过 8 MiB");
            out.write(buf, 0, n);
        }
        byte[] raw = out.toByteArray();
        if (ext.equals("aesbin")) return decrypt(name, raw);
        if (!ext.equals("bin")) return intelHex(name, raw);
        if (raw.length >= 4 && u32(raw, 0) == 0x42534541L)
            throw new IOException("检测到 AESB 文件头，请将后缀改为 .aesbin");
        return new Firmware(name, raw, 0x08000000L, 0);
    }

    private static Firmware decrypt(String name, byte[] b) throws Exception {
        if (b.length < 64 || b.length % 16 != 0 || u32(b, 0) != 0x42534541L ||
                b[4] != 1 || b[5] != 1 || b[6] != 48 || b[7] != 0)
            throw new IOException("AESBIN 文件头、版本或长度异常");
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        // 与配套 aesbin.py 的发布格式保持一致，设备只接收解密后的载荷。
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(
            "SWDPROG-AES128-K".getBytes(StandardCharsets.US_ASCII), "AES"), new IvParameterSpec(b, 16, 16));
        byte[] plain;
        try {
            plain = cipher.doFinal(b, 48, b.length - 48);
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("AESBIN 解密失败，请检查文件");
        }
        if (plain.length != u32(b, 8) || crc32(plain, plain.length) != u32(b, 32))
            throw new IOException("AESBIN 长度或 CRC32 校验失败");
        return new Firmware(name, plain, u32(b, 12), 68);
    }

    private static Firmware intelHex(String name, byte[] raw) throws IOException {
        // 先确定地址跨度再分配缓冲，避免稀疏 HEX 根据恶意地址申请超大内存。
        long lo = Long.MAX_VALUE, hi = 0;
        byte[] image = null;
        for (int pass = 0; pass < 2; pass++) {
            long base = 0;
            boolean eof = false;
            int lineNo = 0;
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new ByteArrayInputStream(raw), StandardCharsets.UTF_8));
            for (String s; (s = reader.readLine()) != null;) {
                lineNo++;
                if (lineNo == 1 && s.startsWith("\ufeff")) s = s.substring(1);
                s = s.trim();
                if (s.isEmpty()) continue;
                String at = "HEX 第 " + lineNo + " 行";
                if (eof || !s.startsWith(":") || s.length() < 11 || s.length() > 521 || s.length() % 2 == 0)
                    throw new IOException(at + "格式错误");
                byte[] r = new byte[s.length() / 2];
                int sum = 0;
                for (int i = 0; i < r.length; i++) {
                    int a = Character.digit(s.charAt(2*i+1), 16);
                    int b = Character.digit(s.charAt(2*i+2), 16);
                    if (a < 0 || b < 0) throw new IOException(at + "含非法字符");
                    r[i] = (byte)(a*16+b);
                    sum += r[i];
                }
                int n = r[0] & 255, addr = (r[1] & 255)*256 + (r[2] & 255), type = r[3] & 255;
                if (r.length != n+5 || (sum & 255) != 0) throw new IOException(at + "长度或校验和错误");
                if (type == 0) {
                    if (n == 0) continue;
                    long start = base + addr;
                    if (pass == 0) {
                        lo = Math.min(lo, start);
                        hi = Math.max(hi, start + n);
                        if (hi - lo > MAX_IMAGE) throw new IOException("HEX 数据跨度超过 2 MiB");
                    } else System.arraycopy(r, 4, image, (int)(start - lo), n);
                } else if (type == 1 && n == 0 && addr == 0) {
                    eof = true;
                } else if ((type == 2 || type == 4) && n == 2 && addr == 0) {
                    base = ((r[4] & 255L)*256 + (r[5] & 255L)) << (type == 2 ? 4 : 16);
                } else if ((type != 3 && type != 5) || n != 4) {
                    throw new IOException(at + "记录类型或长度异常");
                }
            }
            if (!eof || hi == 0) throw new IOException("HEX 缺少数据或结束记录");
            if (pass == 0) {
                image = new byte[(int)(hi - lo)];
                Arrays.fill(image, (byte)0xff);
            }
        }
        return new Firmware(name, image, lo, 0);
    }
}
