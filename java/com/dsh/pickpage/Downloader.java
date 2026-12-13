package com.dsh.pickpage;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 下载任务管理：把 DownEngine 和 Android 存储接起来 */
public class Downloader {

    public static class Task {
        public String id;
        public String url;
        public String name;
        public String status = "downloading"; // downloading / paused / done / error / cancelled
        public String error;
        public String path;
        public long total = -1;
        public long done;
        public long bps;
        public DownEngine engine;
        public HlsDownloader hls;
        public String kind = "file";
        public int segIdx;
        public int segCount;
        public Thread thread;
        public File dataFile;
        public File stateFile;
    }

    private final Context ctx;
    private final Map<String, Task> tasks = new ConcurrentHashMap<>();
    private final File dir;

    public Downloader(Context ctx) {
        this.ctx = ctx;
        File base = ctx.getExternalFilesDir(null);
        this.dir = new File(base != null ? base : ctx.getCacheDir(), "dl");
        if (!dir.exists()) dir.mkdirs();
    }

    public String start(String url, String name, final int conns) {
        return start(url, name, conns, null);
    }

    public String start(String url, String name, final int conns, final String referer) {
        final Task t = new Task();
        t.id = UUID.randomUUID().toString().substring(0, 8);
        t.url = url;
        t.name = safeName(name);
        t.dataFile = new File(dir, t.id + ".bin");
        t.stateFile = new File(dir, t.id + ".state");

        final DownEngine[] ref = new DownEngine[1];
        DownEngine.Listener l = new DownEngine.Listener() {
            @Override
            public void onProgress(long done, long total, long bps) {
                t.done = done;
                t.total = total;
                t.bps = bps;
            }

            @Override
            public void onFinish(String p) {
                t.status = "downloading"; // 正在写入公共目录
                try {
                    t.done = t.total > 0 ? t.total : t.dataFile.length();
                    t.path = publishFile(t.dataFile, t.name);
                    t.status = "done";
                } catch (Throwable e) {
                    t.status = "error";
                    t.error = "保存失败：" + e.getMessage();
                } finally {
                    if (t.dataFile != null) t.dataFile.delete();
                }
            }

            @Override
            public void onError(String msg) {
                if (!"paused".equals(t.status)) {
                    t.status = "error";
                    t.error = msg;
                }
            }
        };
        DownEngine e = new DownEngine(url, t.dataFile, t.stateFile, conns, l);
        if (referer != null) e.setReferer(referer);
        ref[0] = e;
        t.engine = e;

        Thread th = new Thread(new Runnable() {
            @Override
            public void run() {
                t.engine.start();
                if ("paused".equals(t.status)) return;
                // onFinish 已处理 done/error
            }
        });
        t.thread = th;
        tasks.put(t.id, t);
        th.start();
        return t.id;
    }

    public String startHls(String url, String name) {
        final Task t = new Task();
        t.id = UUID.randomUUID().toString().substring(0, 8);
        t.url = url;
        t.kind = "hls";
        t.name = safeName(name == null || name.isEmpty() ? "video.ts" : name);
        if (!t.name.toLowerCase().endsWith(".ts")) t.name = t.name + ".ts";
        t.dataFile = new File(dir, t.id + ".ts");

        HlsDownloader h = new HlsDownloader(url, t.dataFile, hlsListener(t));
        t.hls = h;
        Thread th = new Thread(new Runnable() {
            @Override
            public void run() {
                t.hls.start();
            }
        });
        t.thread = th;
        tasks.put(t.id, t);
        th.start();
        return t.id;
    }

    /** B 站：按顺序下载每一段，拼成一个 mp4 */
    public String startBili(final java.util.List<String> urls, String name, final String referer) {
        final Task t = new Task();
        t.id = UUID.randomUUID().toString().substring(0, 8);
        t.kind = "bili";
        t.name = safeName(name == null || name.isEmpty() ? "bilibili.mp4" : name);
        if (!t.name.toLowerCase().endsWith(".mp4")) t.name = t.name + ".mp4";
        t.dataFile = new File(dir, t.id + ".mp4");

        Thread th = new Thread(new Runnable() {
            @Override
            public void run() {
                java.io.FileOutputStream out = null;
                try {
                    out = new java.io.FileOutputStream(t.dataFile);
                    for (int i = 0; i < urls.size(); i++) {
                        File part = new File(dir, t.id + "-" + i + ".part");
                        File st = new File(dir, t.id + "-" + i + ".state");
                        DownEngine e = new DownEngine(urls.get(i), part, st, 4, new DownEngine.Listener() {
                            @Override
                            public void onProgress(long done, long total, long bps) {
                                t.done = done;
                                t.total = total;
                                t.bps = bps;
                            }

                            @Override
                            public void onFinish(String p) {
                            }

                            @Override
                            public void onError(String msg) {
                                t.error = msg;
                            }
                        });
                        e.setReferer(referer);
                        e.start();
                        if (e.getError() != null) throw new Exception(e.getError());
                        java.io.FileInputStream in = new java.io.FileInputStream(part);
                        try {
                            byte[] buf = new byte[65536];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        } finally {
                            in.close();
                        }
                        t.done = t.dataFile.length();
                        part.delete();
                        st.delete();
                    }
                    out.flush();
                    out.close();
                    out = null;
                    t.total = t.dataFile.length();
                    t.path = publishFile(t.dataFile, t.name, "video/mp4");
                    t.status = "done";
                } catch (Throwable ex) {
                    t.status = "error";
                    t.error = ex.getMessage();
                } finally {
                    try {
                        if (out != null) out.close();
                    } catch (Exception ignored) {
                    }
                    t.dataFile.delete();
                }
            }
        });
        t.thread = th;
        tasks.put(t.id, t);
        th.start();
        return t.id;
    }

    private HlsDownloader.Listener hlsListener(final Task t) {
        return new HlsDownloader.Listener() {
            @Override
            public void onProgress(long doneSec, long totalSec, int segIndex, int segCount) {
                t.segIdx = segIndex;
                t.segCount = segCount;
            }

            @Override
            public void onFinish(String p) {
                try {
                    t.done = t.dataFile.length();
                    t.total = t.done;
                    t.path = publishFile(t.dataFile, t.name, "video/mp2t");
                    t.status = "done";
                } catch (Throwable e) {
                    t.status = "error";
                    t.error = "保存失败：" + e.getMessage();
                } finally {
                    t.dataFile.delete();
                }
            }

            @Override
            public void onError(String msg) {
                if (!"paused".equals(t.status)) {
                    t.status = "error";
                    t.error = msg;
                }
            }
        };
    }

    public void pause(String id) {
        Task t = tasks.get(id);
        if (t == null) return;
        if (t.engine != null) t.engine.pause();
        if (t.hls != null) t.hls.pause();
        t.status = "paused";
    }

    public void resume(String id) {
        Task t = tasks.get(id);
        if (t == null || "done".equals(t.status)) return;
        if (t.thread != null && t.thread.isAlive()) return;
        t.status = "downloading";
        t.error = null;
        t.segIdx = 0;
        t.done = 0;
        final Task tt = t;
        Thread th = new Thread(new Runnable() {
            @Override
            public void run() {
                if (tt.hls != null) {
                    tt.hls = new HlsDownloader(tt.url, tt.dataFile, hlsListener(tt));
                    tt.hls.start();
                } else {
                    tt.engine.start();
                }
            }
        });
        t.thread = th;
        th.start();
    }

    public void cancel(String id) {
        Task t = tasks.remove(id);
        if (t == null) return;
        if (t.engine != null) t.engine.pause();
        if (t.hls != null) t.hls.pause();
        t.status = "cancelled";
        if (t.thread != null) t.thread.interrupt();
        if (t.dataFile != null) t.dataFile.delete();
        if (t.stateFile != null) t.stateFile.delete();
    }

    public String list() {
        JSONArray arr = new JSONArray();
        for (Task t : tasks.values()) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("name", t.name);
                o.put("url", t.url);
                o.put("status", t.status);
                o.put("total", t.total);
                o.put("done", t.done > 0 ? t.done : (t.engine != null ? t.engine.done() : 0));
                o.put("bps", t.bps);
                o.put("error", t.error == null ? "" : t.error);
                o.put("path", t.path == null ? "" : t.path);
                o.put("kind", t.kind);
                int pct = 0;
                if ("hls".equals(t.kind)) {
                    pct = t.segCount > 0 ? Math.min(100, t.segIdx * 100 / t.segCount) : 0;
                    o.put("segs", t.segIdx + "/" + t.segCount);
                } else {
                    long tot = t.total > 0 ? t.total : 0;
                    pct = tot > 0 ? (int) Math.min(100, t.done * 100 / tot) : 0;
                    o.put("segs", "");
                }
                o.put("pct", "done".equals(t.status) ? 100 : pct);
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr.toString();
    }

    /** 把临时文件写进 下载/DSH-Go/ */
    public String publishFile(File src, String name) throws Exception {
        return publishFile(src, name, null);
    }

    public String publishFile(File src, String name, String mimeHint) throws Exception {
        if (android.os.Build.VERSION.SDK_INT < 29) {
            File base = ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
            File outDir = new File(base, "PickPage");
            if (!outDir.exists()) outDir.mkdirs();
            File dst = new File(outDir, name);
            FileInputStream in = new FileInputStream(src);
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            try {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } finally {
                in.close();
                out.close();
            }
            return dst.getAbsolutePath();
        }
        String mime = (mimeHint == null || mimeHint.isEmpty()) ? guessMime(name) : mimeHint;
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/PickPage");
        Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new Exception("无法创建下载文件");
        OutputStream os = ctx.getContentResolver().openOutputStream(uri);
        FileInputStream in = new FileInputStream(src);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            os.flush();
        } finally {
            in.close();
            if (os != null) os.close();
        }
        return "Download/PickPage/" + name;
    }

    static String guessMime(String name) {
        String n = name.toLowerCase();
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (n.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }

    private static String safeName(String name) {
        String n = name == null ? "" : name.trim();
        n = n.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_");
        if (n.isEmpty()) n = "download-" + System.currentTimeMillis();
        if (n.length() > 80) n = n.substring(n.length() - 80);
        return n;
    }

    public void shutdown() {
        for (Task t : tasks.values()) {
            if (t.engine != null) t.engine.pause();
            if (t.hls != null) t.hls.pause();
        }
    }
}
