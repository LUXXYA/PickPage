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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.util.LinkedHashSet;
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
