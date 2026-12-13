package com.dsh.pickpage;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 多连接分片下载 + 断点续传。纯 Java，不依赖 Android，方便在桌面 JVM 上测试。
 */
public class DownEngine {

    public interface Listener {
        void onProgress(long done, long total, long bps);

        void onFinish(String path);

        void onError(String msg);
    }

    private final String url;
    private final File dataFile;
    private final File stateFile;
    private final int conns;
    private final Listener listener;

    private volatile String referer = null;
    private volatile boolean paused = false;
    private volatile String error = null;
    private volatile long total = -1;
    private volatile boolean ranged = true;
    private volatile long bps = 0;

    private AtomicLong[] dones;
    private long[] starts;
    private long[] ends;
    private int parts = 1;
    private Thread[] threads;
    private volatile boolean running = false;

    public DownEngine(String url, File dataFile, File stateFile, int conns, Listener l) {
        this.url = url;
        this.dataFile = dataFile;
        this.stateFile = stateFile;
        this.conns = Math.max(1, Math.min(8, conns));
        this.listener = l;
    }

    public long done() {
        long s = 0;
        if (dones != null) for (AtomicLong d : dones) if (d != null) s += d.get();
        return s;
    }

    public long size() {
        return total;
    }

    public void setReferer(String r) {
        referer = r;
    }

    public void pause() {
        paused = true;
    }

    public boolean supportsRange() {
        return ranged;
    }

    // ---------------------------------------------------------------- 主流程

    public void start() {
        running = true;
        try {
            prepare();
            if (parts == 0) {
                finish();
                return;
            }
            runParts();
            if (paused) {
                saveState();
            } else {
                finish();
            }
        } catch (Throwable t) {
            error = t.getClass().getSimpleName() + ": " + t.getMessage();
            if (listener != null) listener.onError(error);
        } finally {
            running = false;
        }
    }

    private void finish() throws Exception {
        if (stateFile.exists()) stateFile.delete();
        if (listener != null) listener.onFinish(dataFile.getAbsolutePath());
    }

    private void prepare() throws Exception {
        if (stateFile.exists()) {
            Properties p = new Properties();
            FileInputStream in = new FileInputStream(stateFile);
            try {
                p.load(in);
            } finally {
                in.close();
            }
            if (url.equals(p.getProperty("url"))) {
                total = Long.parseLong(p.getProperty("total", "-1"));
                ranged = "1".equals(p.getProperty("ranged", "1"));
                parts = Integer.parseInt(p.getProperty("parts", "1"));
                dones = new AtomicLong[parts];
                starts = new long[parts];
                ends = new long[parts];
                for (int i = 0; i < parts; i++) {
                    String[] v = p.getProperty("p" + i).split(",");
                    starts[i] = Long.parseLong(v[0]);
                    ends[i] = Long.parseLong(v[1]);
                    dones[i] = new AtomicLong(Long.parseLong(v[2]));
                }
                if (dataFile.exists() && total > 0) {
                    RandomAccessFile r = new RandomAccessFile(dataFile, "rw");
                    try {
                        if (r.length() < total) r.setLength(total);
                    } finally {
                        r.close();
                    }
                }
                if (!ranged) {
                    // 服务器不支持 Range：只能从头下，丢掉旧进度
                    for (AtomicLong d : dones) if (d != null) d.set(0);
                }
                return;
            }
        }
        probe();
    }

    /** 探测大小与是否支持 Range */
    private void probe() throws Exception {
        HttpURLConnection c = open(url, "bytes=0-0");
        int code = c.getResponseCode();
        String cr = c.getHeaderField("Content-Range");
        String ct = c.getContentType();
        if (ct != null && ct.toLowerCase().startsWith("text/html")) {
            c.disconnect();
            throw new Exception("这个地址是网页，不是文件（找页面里的下载按钮或 .zip/.mp4 这类直链）");
        }
        long len = -1;
        if (code == 206 && cr != null && cr.contains("/")) {
            String t = cr.substring(cr.lastIndexOf('/') + 1).trim();
            if (!"*".equals(t)) len = Long.parseLong(t);
            ranged = true;
        } else if (code == 200) {
            len = c.getContentLengthLong();
            ranged = false;
        } else if (code == 416) {
            ranged = false;
            len = -1;
        }
        c.disconnect();

        total = len;
        if (ranged && total > 0 && conns > 1) {
            parts = conns;
        } else {
            parts = 1;
            if (total <= 0) ranged = true; // 用 Range 续传单流；服务器不支持时会失败，下面兜底
        }
        starts = new long[parts];
        ends = new long[parts];
        dones = new AtomicLong[parts];

        RandomAccessFile r = new RandomAccessFile(dataFile, "rw");
        try {
            if (total > 0) r.setLength(total);
            else r.setLength(0);
        } finally {
            r.close();
        }

        if (parts == 1) {
            starts[0] = 0;
            ends[0] = total > 0 ? total - 1 : -1;
            dones[0] = new AtomicLong(0);
        } else {
            long chunk = (total + parts - 1) / parts;
            for (int i = 0; i < parts; i++) {
                starts[i] = i * chunk;
                ends[i] = Math.min(total - 1, starts[i] + chunk - 1);
                dones[i] = new AtomicLong(0);
            }
        }
        saveState();
    }

    private void runParts() throws Exception {
        paused = false;
        threads = new Thread[parts];
        final long t0 = System.currentTimeMillis();
        lastCheck = t0;
        for (int i = 0; i < parts; i++) {
            final int idx = i;
            threads[i] = new Thread(new Runnable() {
                @Override
                public void run() {
                    partLoop(idx);
                }
            });
            threads[i].start();
        }
        // 进度回报
        while (anyAlive()) {
            Thread.sleep(400);
            long d = done();
            long now = System.currentTimeMillis();
            if (now > lastCheck) {
                long inst = (d - lastDone) * 1000 / (now - lastCheck);
                bps = bps == 0 ? inst : (bps * 2 + inst) / 3;
                lastDone = d;
                lastCheck = now;
            }
            if (listener != null) listener.onProgress(d, total, bps);
            if (paused) {
                for (Thread t : threads) if (t != null) t.interrupt();
            }
        }
        for (Thread t : threads) if (t != null) t.join(3000);
        if (!paused) checkComplete();
    }

    private volatile long lastCheck;
    private volatile long lastDone;

    private boolean anyAlive() {
        for (Thread t : threads) if (t != null && t.isAlive()) return true;
        return false;
    }

    private void checkComplete() throws Exception {
        for (int i = 0; i < parts; i++) {
            long need = ends[i] < 0 ? -1 : ends[i] - starts[i] + 1;
            if (need > 0 && dones[i].get() < need) {
                throw new Exception("未完成：分片 " + i + " 只到 " + dones[i].get() + "/" + need);
            }
        }
        if (total > 0 && dataFile.length() != total) {
            throw new Exception("文件大小不符：" + dataFile.length() + " != " + total);
        }
    }

    private void partLoop(int i) {
        int attempt = 0;
        long persisted = 0;
        while (!paused) {
            long from = starts[i] + dones[i].get();
            long to = ends[i];
            if (to >= 0 && from > to) return;

            HttpURLConnection c = null;
            RandomAccessFile raf = null;
            try {
                String range = ranged
                        ? "bytes=" + from + "-" + (to >= 0 ? String.valueOf(to) : "")
                        : null;
                c = open(url, range);
                int code = c.getResponseCode();
                if (code >= 400) throw new Exception("HTTP " + code);

                long writeFrom = from;
                if (code == 200 && from > 0) {
                    // 服务器忽略了 Range，只能从头写
                    dones[i].set(0);
                    writeFrom = 0;
                }
                if (code == 200 && ranged && parts > 1) {
                    throw new Exception("服务器不支持分片下载（HTTP 200）");
                }

                raf = new RandomAccessFile(dataFile, "rw");
                raf.seek(writeFrom);
                from = writeFrom;
                InputStream in = c.getInputStream();
                byte[] buf = new byte[64 * 1024];
                int n;
                attempt = 0;
                while ((n = in.read(buf)) > 0 && !paused) {
                    if (to >= 0 && from + n > to + 1) n = (int) (to - from + 1);
                    raf.write(buf, 0, n);
                    from += n;
                    dones[i].addAndGet(n);
                    if (dones[i].get() - persisted > 1 << 20) {
                        persisted = dones[i].get();
                        saveState();
                    }
                    if (to >= 0 && from > to) break;
                }
                in.close();
                return;
            } catch (Throwable t) {
                if (paused) return;
                attempt++;
                if (attempt > 4) {
                    if (listener != null) listener.onError("下载失败：" + t.getMessage());
                    paused = true;
                    return;
                }
                try {
                    Thread.sleep(300L * attempt);
                } catch (InterruptedException ie) {
                    if (paused) return;
                }
            } finally {
                if (raf != null) try {
                    raf.close();
                } catch (Exception ignored) {
                }
                if (c != null) c.disconnect();
            }
        }
    }

    private HttpURLConnection open(String u, String range) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/122 Mobile Safari/537.36");
        c.setRequestProperty("Accept-Encoding", "identity");
        if (referer != null) {
            c.setRequestProperty("Referer", referer);
            c.setRequestProperty("Origin", referer);
        }
        if (range != null) c.setRequestProperty("Range", range);
        return c;
    }

    private void saveState() {
        try {
            Properties p = new Properties();
            p.setProperty("url", url);
            p.setProperty("total", String.valueOf(total));
            p.setProperty("ranged", ranged ? "1" : "0");
            p.setProperty("parts", String.valueOf(parts));
            for (int i = 0; i < parts; i++) {
                p.setProperty("p" + i, starts[i] + "," + ends[i] + "," + dones[i].get());
            }
            File tmp = new File(stateFile.getAbsolutePath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                p.store(out, null);
            } finally {
                out.close();
            }
            if (!tmp.renameTo(stateFile)) {
                stateFile.delete();
                tmp.renameTo(stateFile);
            }
        } catch (Throwable ignored) {
        }
    }

    public String getError() {
        return error;
    }

    public boolean isRunning() {
        return running;
    }

    /** 测试用：完整读一遍文件算摘要 */
    public static String sha1(File f) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
        } finally {
            in.close();
        }
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    static String readAll(InputStream in) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        return sb.toString();
    }
}
