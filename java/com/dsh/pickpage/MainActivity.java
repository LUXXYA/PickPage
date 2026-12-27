package com.dsh.pickpage;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

public class MainActivity extends Activity {

    private WebView web;
    private WebView pickWeb;
    private LinearLayout pickBar;
    private TextView barText;
    private Button barBtn;
    private boolean sniffMode = false;
    private final LinkedHashSet<String> sniffed = new LinkedHashSet<String>();
    private final Handler ui = new Handler();
    private String pickerJs = "";
    private String sniffJs = "";
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Map<Integer, String> bodies = new ConcurrentHashMap<>();
    private Downloader downloader;
    // 音频转换相关
    private String selAudioPath = "";
    private static final int REQ_PICK_AUDIO = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        downloader = new Downloader(this);
        pickerJs = readAsset("picker.js");
        sniffJs = readAsset("sniff.js");

        final float d = getResources().getDisplayMetrics().density;
        int pad = (int) (12 * d);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFFEF7FF);

        pickBar = new LinearLayout(this);
        pickBar.setOrientation(LinearLayout.HORIZONTAL);
        pickBar.setGravity(Gravity.CENTER_VERTICAL);
        pickBar.setBackgroundColor(0xFFEADDFF);
        pickBar.setPadding(pad, (int) (6 * d), pad, (int) (6 * d));
        pickBar.setVisibility(View.GONE);

        barText = new TextView(this);
        barText.setText("点一下列表里的任意一条");
        barText.setTextSize(13);
        barText.setTextColor(0xFF21005D);
        pickBar.addView(barText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        barBtn = new Button(this);
        barBtn.setText("取消");
        barBtn.setAllCaps(false);
        barBtn.setTextSize(13);
        barBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sniffMode) {
                    finishSniff();
                } else {
                    closePicker();
                    callJs("if(window.__pickCancelled)window.__pickCancelled()");
                }
            }
        });
        pickBar.addView(barBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout frame = new FrameLayout(this);

        web = buildWeb();
        web.addJavascriptInterface(new Bridge(), "Bridge");
        frame.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pickWeb = buildWeb();
        pickWeb.addJavascriptInterface(new PickBridge(), "Android");
        pickWeb.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                if (sniffMode) {
                    try {
                        addSniffed(req.getUrl().toString());
                    } catch (Throwable ignored) {
                    }
                }
                return null;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                try {
                    view.evaluateJavascript(sniffMode ? sniffJs : pickerJs, null);
                } catch (Throwable ignored) {
                }
            }
        });
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        pickWeb.setVisibility(View.GONE);
        frame.addView(pickWeb, plp);

        root.addView(pickBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(frame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        web.loadUrl("file:///android_asset/index.html");
    }

    private WebView buildWeb() {
        WebView v = new WebView(this);
        WebSettings s = v.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setBuiltInZoomControls(false);
        s.setUseWideViewPort(false);
        s.setLoadWithOverviewMode(false);
        v.setWebViewClient(new WebViewClient());
        return v;
    }

    @Override
    public void onBackPressed() {
        if (pickWeb != null && pickWeb.getVisibility() == View.VISIBLE) {
            closePicker();
            callJs("if(window.__pickCancelled)window.__pickCancelled()");
            return;
        }
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (downloader != null) downloader.shutdown();
        super.onDestroy();
    }

    private void openPicker(String url) {
        sniffMode = false;
        barText.setText("点一下列表里的任意一条");
        barBtn.setText("取消");
        pickBar.setVisibility(View.VISIBLE);
        pickWeb.setVisibility(View.VISIBLE);
        pickWeb.loadUrl(url);
    }

    private void openSniff(String url) {
        sniffMode = true;
        sniffed.clear();
        barText.setText("嗅探中：已发现 0 个资源");
        barBtn.setText("完成");
        pickBar.setVisibility(View.VISIBLE);
        pickWeb.setVisibility(View.VISIBLE);
        tick();
        pickWeb.loadUrl(url);
    }

    private void tick() {
        if (!sniffMode) return;
        barText.setText("嗅探中：已发现 " + sniffed.size() + " 个资源，播一下视频再点完成");
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                tick();
            }
        }, 900);
    }

    private void addSniffed(final String url) {
        if (!Sniffer.isMedia(url)) return;
        synchronized (sniffed) {
            if (sniffed.size() > 120) return;
            sniffed.add(url);
        }
    }

    private void finishSniff() {
        sniffMode = false;
        org.json.JSONArray arr = new org.json.JSONArray();
        synchronized (sniffed) {
            for (String u : sniffed) {
                try {
                    JSONObject o = new JSONObject();
                    o.put("url", u);
                    o.put("name", Sniffer.nameFor(u, "media"));
                    o.put("hls", Sniffer.isHls(u));
                    arr.put(o);
                } catch (Throwable ignored) {
                }
            }
        }
        closePicker();
        callJs("window.__sniffed(" + JSONObject.quote(arr.toString()) + ")");
    }

    private void closePicker() {
        sniffMode = false;
        ui.removeCallbacksAndMessages(null);
        pickBar.setVisibility(View.GONE);
        pickWeb.setVisibility(View.GONE);
        pickWeb.loadUrl("about:blank");
    }

    private void callJs(final String js) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    web.evaluateJavascript(js, null);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private String readAsset(String name) {
        try {
            InputStream in = getAssets().open(name);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bos.write(b, 0, n);
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable e) {
            return "";
        }
    }

    /** 点选页回调 */
    private class PickBridge {
        @JavascriptInterface
        public void picked(final String json) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    closePicker();
                    callJs("window.__picked(" + JSONObject.quote(json) + ")");
                }
            });
        }

        @JavascriptInterface
        public void addMedia(String url) {
            addSniffed(url);
        }

        @JavascriptInterface
        public void cancel() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    closePicker();
                    callJs("if(window.__pickCancelled)window.__pickCancelled()");
                }
            });
        }
    }

    private class Bridge {

        @JavascriptInterface
        public void openPicker(String url) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openPicker(url);
                }
            });
        }

        @JavascriptInterface
        public void sniff(final String url) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openSniff(url);
                }
            });
        }

        @JavascriptInterface
        public String openTerminal(final String cmd) {
            // 先试直接把命令交给 Termux 执行
            try {
                Intent i = new Intent("com.termux.RUN_COMMAND");
                i.setClassName("com.termux", "com.termux.app.RunCommandService");
                i.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash");
                i.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{"-c", cmd});
                i.putExtra("com.termux.RUN_COMMAND_BACKGROUND", false);
                startService(i);
                return "OK-RUN";
            } catch (Throwable ignored) {
            }
            // 退回：只打开 Termux，命令已在剪贴板
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage("com.termux");
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                    return "OK-OPEN";
                }
            } catch (Throwable ignored) {
            }
            return "ERR 没装 Termux，去应用商店装一个";
        }

        @JavascriptInterface
        public String openFolder() {
            String[] uris = new String[]{
                    "content://com.android.externalstorage.documents/document/primary%3ADownload%2FPickPage",
                    "content://com.android.externalstorage.documents/document/primary%3ADownload"
            };
            for (String u : uris) {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(Uri.parse(u), "vnd.android.document/directory");
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return "OK";
                } catch (Throwable ignored) {
                }
            }
            return "ERR 没有可用的文件管理器";
        }

        @JavascriptInterface
        public String downloadDir() {
            return "Download/PickPage";
        }

        @JavascriptInterface
        public String openUrl(String url) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return "OK";
            } catch (Throwable e) {
                return "ERR " + e.getMessage();
            }
        }

        @JavascriptInterface
        public String appVersion() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Throwable e) {
                return "";
            }
        }

        @JavascriptInterface
        public String copy(String text) {
            try {
                final ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("拾页", text));
                return "OK";
            } catch (Throwable e) {
                return "ERR " + e.getMessage();
            }
        }

        @JavascriptInterface
        public void biliResolve(final int cbId, final String input, final int qn) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    String json;
                    try {
                        String cookie = CookieManager.getInstance().getCookie("https://www.bilibili.com");
                        BiliResolver.Result r = BiliResolver.resolve(input, cookie, qn <= 0 ? 80 : qn);
                        JSONObject o = new JSONObject();
                        o.put("ok", true);
                        o.put("title", r.title);
                        o.put("qn", r.qn);
                        o.put("quality", BiliResolver.qualityName(r.qn));
                        o.put("size", r.size);
                        o.put("urls", new JSONArray(r.urls));
                        json = o.toString();
                    } catch (Throwable e) {
                        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        json = "{\"ok\":false,\"error\":" + JSONObject.quote(msg) + "}";
                    }
                    callJs("window.__biliDone(" + cbId + "," + JSONObject.quote(json) + ")");
                }
            });
        }

        @JavascriptInterface
        public String dlStartBili(String urlsJson, String name) {
            try {
                JSONArray arr = new JSONArray(urlsJson);
                java.util.List<String> urls = new java.util.ArrayList<String>();
                for (int i = 0; i < arr.length(); i++) urls.add(arr.getString(i));
                return downloader.startBili(urls, name, "https://www.bilibili.com/");
            } catch (Throwable e) {
                return "ERR " + e.getMessage();
            }
        }

        @JavascriptInterface
        public void douyinResolve(final int cbId, final String input) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    String json;
                    try {
                        String cookie = CookieManager.getInstance().getCookie("https://www.douyin.com");
                        DouyinResolver.Result r = DouyinResolver.resolve(input, cookie);
                        JSONObject o = new JSONObject();
                        o.put("ok", true);
                        o.put("title", r.title);
                        o.put("size", r.size);
                        o.put("url", r.url);
                        o.put("id", r.id);
                        json = o.toString();
                    } catch (Throwable e) {
                        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        json = "{\"ok\":false,\"error\":" + JSONObject.quote(msg) + "}";
                    }
                    callJs("window.__douyinDone(" + cbId + "," + JSONObject.quote(json) + ")");
                }
            });
        }

        @JavascriptInterface
        public String dlStartRef(String url, String name, int conns, String referer) {
            try {
                return downloader.start(url, name, conns, referer);
            } catch (Throwable e) {
                return "ERR " + e.getMessage();
            }
        }

        @JavascriptInterface
        public String dlStartHls(String url, String name) {
            try {
                return downloader.startHls(url, name);
            } catch (Throwable e) {
                return "ERR " + e.getMessage();
            }
        }

        @JavascriptInterface
        public void fetch(final int id, final String url, final String ua) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        String body = httpGet(url, ua);
                        bodies.put(id, body);
                        callJs("window.__fetchDone(" + id + ",true,'')");
                    } catch (Throwable e) {
                        String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
                        callJs("window.__fetchDone(" + id + ",false," + JSONObject.quote(msg) + ")");
                    }
                }
            });
        }

        @JavascriptInterface
        public String take(int id) {
            String b = bodies.remove(id);
            return b == null ? "" : b;
        }

        @JavascriptInterface
        public String saveFile(String name, String content, String mime) {
            try {
                return "OK " + writeDownloads(name, content, mime == null || mime.isEmpty() ? "text/plain" : mime);
            } catch (Throwable e) {
                return "ERR " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
        }

        @JavascriptInterface
        public String saveXlsx(String name, String headersJson, String rowsJson) {
            try {
                JSONArray h = new JSONArray(headersJson);
                JSONArray r = new JSONArray(rowsJson);
                String[] headers = new String[h.length()];
                for (int i = 0; i < h.length(); i++) headers[i] = h.optString(i);
                String[][] rows = new String[r.length()][];
                for (int i = 0; i < r.length(); i++) {
                    JSONArray line = r.getJSONArray(i);
                    String[] cells = new String[line.length()];
                    for (int j = 0; j < line.length(); j++) cells[j] = line.optString(j);
                    rows[i] = cells;
                }
                File tmp = new File(getCacheDir(), "export.xlsx");
                XlsxWriter.write(tmp, headers, rows);
                String path = downloader.publishFile(tmp, name,
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
                tmp.delete();
                return "OK " + path;
            } catch (Throwable e) {
                return "ERR " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
        }

        @JavascriptInterface
        public String dlStart(String url, String name, int conns) {
            try {
                return downloader.start(url, name, conns);
            } catch (Throwable e) {
                return "ERR " + e.getMessage();
            }
        }

        @JavascriptInterface
        public void dlPause(String id) {
            downloader.pause(id);
        }

        @JavascriptInterface
        public void dlResume(String id) {
            downloader.resume(id);
        }

        @JavascriptInterface
        public void dlCancel(String id) {
            downloader.cancel(id);
        }

        @JavascriptInterface
        public String dlList() {
            return downloader.list();
        }

        /* ---- 音频转换（Bridge API） ---- */

        @JavascriptInterface
        public void openAudioPicker() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        // 尝试匹配常见音乐格式，也允许所有音频类型
                        intent.setType("*/*");
                        ((MainActivity) MainActivity.this).startPickAudio(intent);
                    } catch (Throwable e) {
                        callJs("window.__audioPicked(null)");
                    }
                }
            });
        }

        @JavascriptInterface
        public void convertAudio(final String fileUri, final String targetFormat, final boolean skipDecrypt) {
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    String uriStr = "";
                    try { uriStr = Uri.parse(fileUri).getPath(); } catch (Exception ignored) {}
                    if (uriStr == null || uriStr.isEmpty()) {
                        // 通过 ContentProvider URI 获取真实路径
                        uriStr = getRealPathFromUri(Uri.parse(fileUri));
                    }
                    if (uriStr == null) {
                        callJs("window.__convertDone(\"ERR\",\"无法打开文件\")");
                        return;
                    }

                    JSONObject result = new JSONObject();
                    try {
                        // 1. 检测格式
                        String fmt = ConvertWorker.detectFormat(uriStr);
                        result.put("detected_format", fmt);
                        String inputCopy = null;
                        File decryptedFile = null;

                        // 2. 对加密格式做脱壳
                        if (!skipDecrypt && ("qmc".equals(fmt) || "ncm".equals(fmt) || "kgm".equals(fmt) || "vpr".equals(fmt))) {
                            File tmpDir = getCacheDir();
                            String baseName = new File(uriStr).getName();
                            String outName = baseName.replaceFirst("\\.[^.]+$", "") + "_decrypted." + fmt;
                            File decFile = new File(tmpDir, outName);
                            String msg = ConvertWorker.unshellEncrypted(uriStr, decFile.getAbsolutePath(), fmt);
                            result.put("unshell_msg", msg);
                            decryptedFile = decFile;
                            inputCopy = decFile.getAbsolutePath();
                        } else if (!skipDecrypt && !fmt.equals("auto")) {
                            // 非标准格式但也不是加密：直接复制一份到缓存区操作
                            File tmpDir = getCacheDir();
                            String baseName = new File(uriStr).getName();
                            String outName = baseName.replaceFirst("\\.[^.]+$", "") + ".copy";
                            File copyFile = new File(tmpDir, outName);
                            copyFile(uriStr, copyFile.getAbsolutePath());
                            inputCopy = copyFile.getAbsolutePath();
                        } else {
                            // auto 或不跳脱壳：直接拷贝
                            File tmpDir = getCacheDir();
                            String baseName = new File(uriStr).getName();
                            String outName = baseName.replaceFirst("\\.[^.]+$", "") + ".orig";
                            File origFile = new File(tmpDir, outName);
                            copyFile(uriStr, origFile.getAbsolutePath());
                            inputCopy = origFile.getAbsolutePath();
                        }

                        // 3. 判断输出格式后缀
                        String ext = mapExt(targetFormat);
                        String outBaseName = decryptedFile != null
                                ? decryptedFile.getName().replaceFirst("\\.[^.]+$", "")
                                : new File(inputCopy).getName().replaceFirst("\\.[^.]+$", "");
                        
                        // ffmpeg 在 Termux 的 /data/data/com.termux/files/usr/bin/ffmpeg
                        String ffbin = "/data/data/com.termux/files/usr/bin/ffmpeg";
                        // 输出到 Download/PickPage 目录
                        String outDir = android.os.Environment.getExternalStoragePublicDirectory(
                                android.os.Environment.DIRECTORY_DOWNLOADS).getAbsolutePath() + "/PickPage";
                        new File(outDir).mkdirs();
                        String cmd;
                        
                        if ("raw".equals(fmt)) {
                            // 已脱壳但未知具体格式，让 ffmpeg 自动识别
                            cmd = String.format(
                                    "%s -i \"%s\" -codec:a libmp3lame -q:a 2 -y \"%s/%s.mp3\"",
                                    ffbin, inputCopy, outDir, outBaseName);
                        } else {
                            cmd = String.format(
                                    "%s -i \"%s\" -vn -codec:a lib%s -q:a 2 -y \"%s/%s.%s\"",
                                    ffbin, inputCopy, targetFormatToCodec(targetFormat),
                                    outDir, outBaseName, ext);
                        }

                        result.put("cmd_hint", cmd);

                        // 4. 生成 shell 命令返回给 JS，由用户粘贴到 Termux 或自动执行
                        List<String> args = new ArrayList<>();
                        args.add("-c");
                        args.add(cmd);
                        JSONArray arr = new JSONArray();
                        for (String a : args) arr.put(a);
                        result.put("termux_args", arr);

                        // 保存输出路径供后续下载
                        String outFile = outDir + "/" + outBaseName + "." + ext;
                        result.put("output_file", outFile);
                        result.put("success", true);

                    } catch (Exception e) {
                        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        try {
                            result.put("success", false);
                            result.put("error", msg);
                        } catch (Exception ignored) {}
                    }
                    callJs("window.__convertDone(" + JSONObject.quote(result.toString()) + ")");
                }
            });
        }

        private String mapExt(String format) {
            switch (format) {
                case "mp3": return "mp3";
                case "flac": return "flac";
                case "aac": return "m4a"; // AAC 通常放在 .m4a 容器里
                case "ogg": return "ogg";
                case "wav": return "wav";
                case "wma": return "wma";
                case "m4a": return "m4a";
                default: return "mp3";
            }
        }

        private String targetFormatToCodec(String format) {
            switch (format) {
                case "mp3": return "libmp3lame";
                case "flac": return "flac";
                case "aac": return "aac";
                case "ogg": return "libvorbis";
                case "wav": return "pcm_s16le";
                case "wma": return "wmav2";
                case "m4a": return "aac";
                default: return "libmp3lame";
            }
        }

        /** 从 ContentProvider URI 获取真实文件路径 */
        private String getRealPathFromUri(Uri uri) {
            try {
                String[] proj = {android.provider.MediaStore.Images.Media.DATA};
                android.content.ContentResolver cr = getContentResolver();
                android.database.Cursor cursor = cr.query(uri, proj, null, null, null);
                if (cursor != null) {
                    try {
                        int idx = cursor.getColumnIndexOrThrow(android.provider.MediaStore.Images.Media.DATA);
                        if (cursor.moveToFirst()) return cursor.getString(idx);
                    } finally {
                        cursor.close();
                    }
                }
                // 回退：尝试用 openInputStream 复制到临时文件
                java.io.File tmp = new java.io.File(getCacheDir(), "tmp_audio_" + System.nanoTime());
                InputStream is = cr.openInputStream(uri);
                FileOutputStream os = new FileOutputStream(tmp);
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                is.close();
                os.close();
                return tmp.getAbsolutePath();
            } catch (Exception e) {
                return null;
            }
        }

        private void copyFile(String src, String dst) throws Exception {
            FileInputStream fin = new FileInputStream(src);
            FileOutputStream fout = new FileOutputStream(dst);
            byte[] buf = new byte[8192];
            int n;
            while ((n = fin.read(buf)) > 0) fout.write(buf, 0, n);
            fin.close();
            fout.close();
        }
    }

    /* ---- 启动文件选择器 ---- */
    private void startPickAudio(Intent intent) {
        startActivityForResult(intent, REQ_PICK_AUDIO);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_AUDIO && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                selAudioPath = uri.toString();
                // 尝试获取文件名
                String name = "";
                try {
                    name = uri.getLastPathSegment() != null ? uri.getLastPathSegment() : "audio";
                } catch (Exception ignored) {}
                callJs("window.__audioPicked({\"uri\":\"" + uri.toString() + "\",\"name\":\"" + esc(name) + "\"})");
            }
        }
    }

    private String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\"", "\\\"");
    }

    private String writeDownloads(String name, String content, String mime) throws Exception {
        File tmp = new File(getCacheDir(), "export-" + System.nanoTime() + ".tmp");
        java.io.FileOutputStream os = new java.io.FileOutputStream(tmp);
        try {
            os.write(content.getBytes("UTF-8"));
            os.flush();
        } finally {
            os.close();
        }
        try {
            return downloader.publishFile(tmp, name, mime);
        } finally {
            tmp.delete();
        }
    }

    private String httpGet(String urlStr, String ua) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setInstanceFollowRedirects(true);
        c.setRequestMethod("GET");
        c.setRequestProperty("User-Agent", ua == null || ua.isEmpty()
                ? "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122 Mobile Safari/537.36"
                : ua);
        c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        c.setRequestProperty("Accept-Encoding", "gzip");

        int code = c.getResponseCode();
        if (code >= 400) {
            throw new Exception("HTTP " + code + " " + c.getResponseMessage());
        }
        InputStream raw = c.getInputStream();
        String enc = c.getContentEncoding();
        InputStream in = (enc != null && enc.toLowerCase().contains("gzip")) ? new GZIPInputStream(raw) : raw;

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        in.close();
        String ct = c.getContentType();
        c.disconnect();

        byte[] data = bos.toByteArray();
        String charset = null;
        if (ct != null) {
            Matcher m = Pattern.compile("charset=([\\w\\-]+)", Pattern.CASE_INSENSITIVE).matcher(ct);
            if (m.find()) charset = m.group(1);
        }
        if (charset == null) {
            String head = new String(data, 0, Math.min(data.length, 2048), Charset.forName("ISO-8859-1"));
            Matcher m = Pattern.compile("charset=[\"']?([\\w\\-]+)", Pattern.CASE_INSENSITIVE).matcher(head);
            if (m.find()) charset = m.group(1);
        }
        boolean ok = false;
        try {
            Charset.forName(charset);
            ok = charset != null;
        } catch (Throwable ignored) {
        }
        return new String(data, ok ? Charset.forName(charset) : Charset.forName("UTF-8"));
    }
}
