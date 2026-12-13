package com.dsh.pickpage;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * B 站视频解析：拿标题、清晰度、可下载地址。
 * 走 playurl 的 html5 通道，拿到的是一体化 mp4（自带音轨，不用合流）。
 */
public class BiliResolver {

    public static class Result {
        public String title = "";
        public String bvid = "";
        public int qn;
        public long size;
        public List<String> urls = new ArrayList<String>();
    }

    private static final Pattern BV = Pattern.compile("(BV[0-9A-Za-z]{10})");
    private static final Pattern AV = Pattern.compile("av(\\d+)", Pattern.CASE_INSENSITIVE);

    public static String idOf(String input) {
        if (input == null) return null;
        Matcher m = BV.matcher(input);
        if (m.find()) return m.group(1);
        Matcher a = AV.matcher(input);
        if (a.find()) return "av" + a.group(1);
        return null;
    }

    public static Result resolve(String input, String cookie) throws Exception {
        return resolve(input, cookie, 80);
    }

    public static Result resolve(String input, String cookie, int qn) throws Exception {
        String id = idOf(input);
        if (id == null) throw new Exception("这不是 B 站视频链接（需要 BV 号）");

        String viewUrl = id.startsWith("av")
                ? "https://api.bilibili.com/x/web-interface/view?aid=" + id.substring(2)
                : "https://api.bilibili.com/x/web-interface/view?bvid=" + id;

        Map<String, Object> v = asMap(MiniJson.parse(get(viewUrl, cookie)));
        if (num(v.get("code")) != 0) throw new Exception("接口返回：" + v.get("message"));
        Map<String, Object> data = asMap(v.get("data"));

        Result r = new Result();
        r.bvid = id;
        r.title = String.valueOf(data.get("title"));

        long cid = num(data.get("cid"));
        List<Object> pages = asList(data.get("pages"));
        if (cid <= 0 && !pages.isEmpty()) cid = num(asMap(pages.get(0)).get("cid"));
        if (cid <= 0) throw new Exception("没拿到 cid");

        String play = "https://api.bilibili.com/x/player/playurl?"
                + (id.startsWith("av") ? "avid=" + id.substring(2) : "bvid=" + id)
                + "&cid=" + cid
                + "&qn=" + qn + "&fnval=1&fourk=1&platform=html5&high_quality=1";

        Map<String, Object> p = asMap(MiniJson.parse(get(play, cookie)));
        if (num(p.get("code")) != 0) throw new Exception("取播放地址失败：" + p.get("message"));
        Map<String, Object> pd = asMap(p.get("data"));
        r.qn = (int) num(pd.get("quality"));

        List<Object> durl = asList(pd.get("durl"));
        if (durl.isEmpty()) throw new Exception("这个视频没有可下载的地址（可能是付费/版权内容）");
        for (Object o : durl) {
            Map<String, Object> d = asMap(o);
            String u = String.valueOf(d.get("url"));
            if (u.startsWith("http")) {
                r.urls.add(u);
                r.size += num(d.get("size"));
            }
        }
        if (r.urls.isEmpty()) throw new Exception("播放地址为空");
        return r;
    }

    public static String qualityName(int qn) {
        switch (qn) {
            case 120:
                return "4K";
            case 116:
                return "1080P60";
            case 112:
                return "1080P+";
            case 80:
                return "1080P";
            case 74:
                return "720P60";
            case 64:
                return "720P";
            case 32:
                return "480P";
            case 16:
                return "360P";
            default:
                return qn + "P";
        }
    }

    private static String get(String url, String cookie) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122 Mobile Safari/537.36");
        c.setRequestProperty("Referer", "https://www.bilibili.com/");
        c.setRequestProperty("Origin", "https://www.bilibili.com");
        if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
        int code = c.getResponseCode();
        if (code >= 400) throw new Exception("HTTP " + code);
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bos.write(b, 0, n);
        in.close();
        c.disconnect();
        return new String(bos.toByteArray(), "UTF-8");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : new java.util.HashMap<String, Object>();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object o) {
        return o instanceof List ? (List<Object>) o : new ArrayList<Object>();
    }

    private static long num(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        return 0;
    }
}
