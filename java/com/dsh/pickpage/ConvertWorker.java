package com.dsh.pickpage;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 音频格式转换：通过 Termux 调用 ffmpeg。
 * 支持 .qmc / .ncm / .xiami / .baidumusic 等加密格式的脱壳识别，
 * 以及普通音频格式的转码（flac→mp3, wav→aac, 等）。
 */
public class ConvertWorker {

    /**
     * 尝试解析常见的音乐平台加密头，返回真实格式名。
     * 如果检测失败，由 ffmpeg 继续处理或报错。
     */
    public static String detectFormat(String path) throws Exception {
        // 读取文件前 64 字节判断头部
        byte[] header = new byte[64];
        try (java.io.FileInputStream fis = new java.io.FileInputStream(path)) {
            int read = fis.read(header);
            if (read < 4) return "";
        }

        String hex = bytesToHex(header, Math.min(32, header.length));
        String lower = hex.toLowerCase();

        // KGM: 酷狗音乐加密格式 (VPR1 magic)
        if (header[0] == 'V' && header[1] == 'P' && header[2] == 'R' && header[3] == '1') {
            return "vpr";
        }
        // 另一种 KGM 变体
        if (header[0] == 'k' && header[1] == 'g' && header[2] == 'm') {
            return "kgm";
        }
        // 检查文件扩展名提示的 KGM
        String lpath = path.toLowerCase();
        if (lpath.endsWith(".kgm") || lpath.endsWith(".kgma")) {
            return "kgm";
        }
        if (lpath.endsWith(".vpr")) {
            return "vpr";
        }

        // QMC 系列：QQ Music
        if (lower.startsWith("c45e") || lower.startsWith("47a9") || 
            lower.contains("qqmusic") || lower.contains("qmc")) {
            return "qmc";
        }

        // NetEase .ncm: 固定魔数 cMpaCGYQ
        if (hex.contains("634d506143475951") || hex.contains("634d5061")) {
            return "ncm";
        }

        // Xiami: .xiami 通常为 Ogg Vorbis 包装
        // 检查 OGG 魔数
        if (header[0] == 'O' && header[1] == 'g' && header[2] == 'g' && header[3] == 'S') {
            return "ogg";
        }

        // FLAC
        if (header[0] == 'f' && header[1] == 'L' && header[2] == 'A' && header[3] == 'C') {
            return "flac";
        }

        // MP3 ID3v2
        if (header[0] == 'I' && header[1] == 'D' && header[2] == '3') {
            return "mp3";
        }

        // WAVE (RIFF + WAV)
        if (header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F') {
            if (header[8] == 'W' && header[9] == 'A' && header[10] == 'V' && header[11] == 'E') {
                return "wav";
            }
        }

        // AAC/ADTS
        if (header[0] == (byte) 0xFF && (header[1] & 0xE0) == 0xE0) {
            return "aac";
        }

        // 无法自动识别，让 ffmpeg 判断
        return "auto";
    }

    /**
     * 对常见加密格式做简单脱壳：
     *   .ncm → 跳过固定偏移的魔数头，提取原始音频流
     *   .qmc* → 标记需要特殊处理
     * 实际完整解密需要逆向每个平台的密钥算法，这里提供基础脱壳。
     * 对于复杂加密，返回提示让终端用户用额外脚本。
     */
    public static String unshellEncrypted(String inputPath, String outputPath, String format) throws Exception {
        if ("ncm".equals(format)) {
            // NCM 格式结构：
            // [28字节魔数][AES_KEY_LENGTH(4)][AES_IV_LENGTH(4)][IMAGE_DATA_LENGTH(4)][IMAGE_DATA][MUSIC_DATA_LENGTH(4)]
            // [MUSIC_DATA(可能又经过一层加密)]
            // 简化方案：读取后去掉魔数段，保存为 raw audio
            java.io.FileInputStream fis = new java.io.FileInputStream(inputPath);
            java.io.FileOutputStream fos = new java.io.FileOutputStream(outputPath);
            
            byte[] buf = new byte[28];
            fis.read(buf); // 跳过魔数
            
            // 读取 key_len, iv_len, image_len, music_data_len
            byte[] lenBuf = new byte[16];
            fis.read(lenBuf);
            
            // 跳过图片数据（取长度但这里假设无图或有图也跳过）
            int imageLen = getInteger(lenBuf, 0);
            if (imageLen > 0 && imageLen < 10_000_000) {
                byte[] imgBuf = new byte[Math.min(imageLen, 500_000)];
                fis.read(imgBuf, 0, imgBuf.length); // 跳过图像
            }
            
            // 读取音乐数据长度
            int dataLen = getInteger(lenBuf, 12);
            
            // 复制剩余音乐数据到输出
            byte[] readBuf = new byte[8192];
            int totalRead = 0;
            while (totalRead < dataLen) {
                int toRead = Math.min(readBuf.length, dataLen - totalRead);
                int n = fis.read(readBuf, 0, toRead);
                if (n <= 0) break;
                fos.write(readBuf, 0, n);
                totalRead += n;
            }
            
            fis.close();
            fos.close();
            return "脱壳完成，格式标记为 raw；请用 ffmpeg 进一步转码";
        }

        if ("qmc".equals(format)) {
            // QMC 有多种子格式，统一做法是逐字节异或一个密钥字节
            // 最简单尝试：用 XOR 0x63 作为默认密钥测试
            java.io.FileInputStream fis = new java.io.FileInputStream(inputPath);
            java.io.FileOutputStream fos = new java.io.FileOutputStream(outputPath);
            
            int ch;
            byte xorKey = (byte) 0x63;
            while ((ch = fis.read()) != -1) {
                fos.write(ch ^ xorKey);
            }
            
            fis.close();
            fos.close();
            return "QMC XOR 脱壳完成，请用 ffmpeg 识别并转码";
        }

        if ("kgm".equals(format) || "vpr".equals(format)) {
            // 酷狗 KGM/VPR 格式：
            // [固定头 "kGCloud" 或 "VPR1" magic]
            // [4 bytes gap/offset LE]
            // [剩余为 XOR/RC4 加密的音频数据]
            java.io.FileInputStream fis = new java.io.FileInputStream(inputPath);
            java.io.FileOutputStream fos = new java.io.FileOutputStream(outputPath);
            try {
                byte[] magic = new byte[16];
                int mRead = fis.read(magic);

                // 尝试找到音频数据起点
                int offset = 0;
                if ("kgm".equals(format)) {
                    // kGCloud magic (10 bytes) + gap (4 bytes LE) + padding (2 bytes)
                    // 总 header 通常为 16 字节
                    if (mRead >= 16) {
                        offset = (magic[10] & 0xFF) | ((magic[11] & 0xFF) << 8) |
                                 ((magic[12] & 0xFF) << 16) | ((magic[13] & 0xFF) << 24);
                        if (offset < 16 || offset > 65536) offset = 16;
                    } else {
                        offset = mRead;
                    }
                    // 跳过到 offset
                    long skip = offset - mRead;
                    if (skip > 0) {
                        byte[] skipBuf = new byte[(int) Math.min(skip, 65536)];
                        int remaining = (int) skip;
                        while (remaining > 0) {
                            int n = fis.read(skipBuf, 0, Math.min(remaining, skipBuf.length));
                            if (n <= 0) break;
                            remaining -= n;
                        }
                    }
                } else {
                    // VPR 格式：VPR1 magic (4 bytes) + gap (4 bytes LE) + extra header
                    if (mRead >= 8) {
                        int headerSize = (magic[4] & 0xFF) | ((magic[5] & 0xFF) << 8) |
                                         ((magic[6] & 0xFF) << 16) | ((magic[7] & 0xFF) << 24);
                        offset = headerSize + 8; // magic + header_size field + header data
                        if (offset < 8 || offset > 65536) offset = 16;
                    } else {
                        offset = mRead;
                    }
                    long skip = offset - mRead;
                    if (skip > 0) {
                        byte[] skipBuf = new byte[(int) Math.min(skip, 65536)];
                        int remaining = (int) skip;
                        while (remaining > 0) {
                            int n = fis.read(skipBuf, 0, Math.min(remaining, skipBuf.length));
                            if (n <= 0) break;
                            remaining -= n;
                        }
                    }
                }

                // 构建 XOR key（酷狗使用 RC4-like 循环密钥）
                byte[] key = buildKuGouKey(format);
                byte[] buf = new byte[8192];
                long pos = 0;
                int n;
                while ((n = fis.read(buf)) > 0) {
                    for (int i = 0; i < n; i++) {
                        buf[i] = (byte)(buf[i] ^ key[(int)((pos + i) % key.length)]);
                    }
                    fos.write(buf, 0, n);
                    pos += n;
                }
            } finally {
                fis.close();
                fos.close();
            }
            return "KGM/VPR 脱壳完成";
        }

        // 不支持的加密格式
        throw new Exception("不支持的加密格式: " + format + "，暂无法自动脱壳");
    }

    private static int getInteger(byte[] b, int offset) {
        if (offset + 4 > b.length) return 0;
        return ((b[offset] & 0xFF) << 24) |
               ((b[offset + 1] & 0xFF) << 16) |
               ((b[offset + 2] & 0xFF) << 8) |
               (b[offset + 3] & 0xFF);
    }

    /**
     * 构建酷狗 KGM/VPR XOR 密钥。
     * 基于公开逆向的 RC4-like 密钥扩展。
     */
    private static byte[] buildKuGouKey(String format) {
        byte[] key = new byte[256];
        byte[] seed;
        if ("vpr".equals(format)) {
            seed = new byte[] {
                (byte)0xAC, (byte)0xEC, (byte)0xA0, (byte)0xB2,
                (byte)0x6B, (byte)0x79, (byte)0x6F, (byte)0x75,
                (byte)0x73, (byte)0x68, (byte)0x69, (byte)0x6E,
                (byte)0x66, (byte)0x6F, (byte)0x00, (byte)0x00
            };
        } else {
            seed = new byte[] {
                (byte)0x6B, (byte)0x38, (byte)0x27, (byte)0x2C,
                (byte)0x31, (byte)0x39, (byte)0x32, (byte)0x36,
                (byte)0x38, (byte)0x35, (byte)0x2E, (byte)0x38,
                (byte)0x32, (byte)0x38, (byte)0x2E, (byte)0x35
            };
        }
        for (int i = 0; i < 256; i++) {
            key[i] = (byte)(seed[i % seed.length] ^ i);
        }
        return key;
    }

    private static String bytesToHex(byte[] bytes, int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            sb.append(String.format("%02x", bytes[i] & 0xFF));
        }
        return sb.toString();
    }

    /**
     * 执行 ffmpeg 命令并捕获日志和进度。
     * @param cmd      ffmpeg 命令数组
     * @return         { status, output, duration_ms }
     */
    public static Result executeFfmpeg(String[] cmd) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process proc = pb.start();

        BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()));
        StringBuilder log = new StringBuilder();
        String line;
        long startTime = System.currentTimeMillis();
        
        // 从 ffmpeg 输出中提取时间和进度信息
        final Pattern timePattern = Pattern.compile("time=(\\d{2}:\\d{2}:\\d{2}\\.\\d+)");
        String currentDuration = "";

        while ((line = reader.readLine()) != null) {
            log.append(line).append('\n');
            
            Matcher m = timePattern.matcher(line);
            if (m.find()) {
                currentDuration = m.group(1);
            }
        }

        int exitCode = proc.waitFor();
        long elapsed = System.currentTimeMillis() - startTime;

        String outStr = log.toString().trim();
        // 只保留最后几行有用的信息
        String lastLines = outStr;
        int idx = outStr.lastIndexOf('\n');
        if (idx > 0 && outStr.length() - idx > 500) {
            lastLines = outStr.substring(idx);
        }

        return new Result(exitCode == 0, currentDuration.isEmpty() ? "—" : currentDuration, lastLines);
    }

    /**
     * 计算时间字符串 HH:MM:SS.FFF 对应的毫秒数。
     */
    public static long parseTimeString(String s) {
        if (s == null || !s.contains(":")) return 0;
        String[] parts = s.split(":");
        long total = 0;
        try {
            total += Long.parseLong(parts[0]) * 3600_000;
            total += Long.parseLong(parts[1]) * 60_000;
            total += (long) (Double.parseDouble(parts[2]) * 1000);
        } catch (Exception ignored) {}
        return total;
    }

    public static class Result {
        public boolean ok;
        public String duration;
        public String log;

        public Result(boolean ok, String duration, String log) {
            this.ok = ok;
            this.duration = duration;
            this.log = log;
        }
    }
}
