package com.dsh.pickpage;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * HLS（m3u8）下载：拉播放列表 → 依序下载分片 → 拼接成一个 .ts 文件。
 * 支持 master 列表自动选最高码率、AES-128 分片解密。纯 Java，可桌面测试。
 */
public class HlsDownloader {

    public interface Listener {
        void onProgress(long doneSec, long totalSec, int segIndex, int segCount);

        void onFinish(String path);

        void onError(String msg);
    }

    private final String url;
    private final File out;
    private final Listener listener;
    private volatile boolean paused = false;

    public HlsDownloader(String url, File out, Listener l) {
        this.url = url;
        this.out = out;
        this.listener = l;
    }

    public void pause() {
        paused = true;
    }

    private static class Seg {
        String uri;
        long dur;
        String keyUri;
        String iv;
        long seq;
    }

    public void start() {
        try {
            String base = url;
            String text = get(url);
            if (text.trim().startsWith("#EXTM3U") == false) {
                throw new Exception("不是 m3u8 播放列表");
            }

            // master 列表：挑码率最高的子列表
            if (text.contains("#EXT-X-STREAM-INF")) {
                String best = pickVariant(text, base);
                if (best == null) throw new Exception("没找到可用码率");
                base = best;
                text = get(base);
            }

            List<Seg> segs = new ArrayList<Seg>();
            Map<String, byte[]> keys = new HashMap<String, byte[]>();
            String keyUri = null;
            String iv = null;
            long seq = 0;
            String[] lines = text.split("\r?\n");
            long pendingDur = 0;
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                    seq = Long.parseLong(line.substring(line.indexOf(':') + 1).trim());
                } else if (line.startsWith("#EXT-X-KEY:")) {
                    String method = attr(line, "METHOD");
                    keyUri = attr(line, "URI");
                    iv = attr(line, "IV");
                    if (keyUri != null) keyUri = abs(keyUri, base);
                    if (method != null && method.startsWith("NONE")) keyUri = null;
                } else if (line.startsWith("#EXTINF:")) {
                    String d = line.substring(8);
                    int comma = d.indexOf(',');
                    if (comma >= 0) d = d.substring(0, comma);
                    try {
                        pendingDur = (long) (Double.parseDouble(d.trim()) * 1000);
                    } catch (Exception e) {
                        pendingDur = 0;
                    }
                } else if (!line.startsWith("#")) {
                    Seg s = new Seg();
                    s.uri = abs(line, base);
                    s.dur = pendingDur;
                    s.keyUri = keyUri;
                    s.iv = iv;
                    s.seq = seq + segs.size();
                    segs.add(s);
                    pendingDur = 0;
                }
            }
            if (segs.isEmpty()) throw new Exception("播放列表里没有分片");

            // 预取密钥
            for (Seg s : segs) {
                if (s.keyUri != null && !keys.containsKey(s.keyUri)) {
                    keys.put(s.keyUri, getBytes(s.keyUri));
                }
            }

            long total = 0;
            for (Seg s : segs) total += s.dur;

            FileOutputStream fos = new FileOutputStream(out);
            long doneSec = 0;
            try {
                for (int i = 0; i < segs.size(); i++) {
                    if (paused) {
                        fos.close();
                        out.delete();
                        return;
                    }
                    Seg s = segs.get(i);
                    byte[] data = getBytes(s.uri);
                    if (s.keyUri != null) data = decrypt(data, keys.get(s.keyUri), s.iv, s.seq);
                    fos.write(data);
                    doneSec += s.dur;
                    if (listener != null) listener.onProgress(doneSec, total, i + 1, segs.size());
                }
                fos.flush();
            } finally {
                fos.close();
            }
            if (listener != null) listener.onFinish(out.getAbsolutePath());
        } catch (Throwable t) {
            if (paused) return;
            if (listener != null) listener.onError(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private String pickVariant(String text, String base) {
        String[] lines = text.split("\r?\n");
        long bestBw = -1;
        String best = null;
        long curBw = 0;
        for (String line : lines) {
            line = line.trim();
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                String bw = attr(line, "BANDWIDTH");
                curBw = bw == null ? 0 : Long.parseLong(bw.trim());
            } else if (!line.isEmpty() && !line.startsWith("#")) {
                if (curBw >= bestBw) {
                    bestBw = curBw;
                    best = abs(line, base);
                }
                curBw = 0;
            }
        }
        return best;
    }

    private static String attr(String line, String name) {
        Matcher m = Pattern.compile(name + "=(\"([^\"]*)\"|[^,]*)").matcher(line);
        if (!m.find()) return null;
        String v = m.group(2) != null ? m.group(2) : m.group(1);
        return v == null ? null : v.trim();
    }

    private static String abs(String u, String base) {
        try {
            return new URL(new URL(base), u).toString();
        } catch (Exception e) {
            return u;
        }
    }

    private static byte[] decrypt(byte[] data, byte[] key, String ivHex, long seq) throws Exception {
        if (key == null || key.length != 16) throw new Exception("密钥无效");
        byte[] iv;
        if (ivHex != null && ivHex.startsWith("0x")) {
            String h = ivHex.substring(2);
            iv = new byte[h.length() / 2];
            for (int i = 0; i < iv.length; i++) {
                iv[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
            }
        } else {
            iv = new byte[16];
            long s = seq;
            for (int i = 15; i >= 0; i--) {
                iv[i] = (byte) (s & 0xff);
                s >>= 8;
            }
        }
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return c.doFinal(data);
    }

    private static String get(String u) throws Exception {
        return new String(getBytes(u), "UTF-8");
    }

    private static byte[] getBytes(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/122 Mobile Safari/537.36");
        int code = c.getResponseCode();
        if (code >= 400) throw new Exception("HTTP " + code);
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        c.disconnect();
        return bos.toByteArray();
    }
}
