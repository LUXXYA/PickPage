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
 * 抖音解析：分享链接 → 视频信息 → 无水印播放地址。
 * 思路是读分享页里的 _ROUTER_DATA，取 play_addr（不是 download_addr，所以没有水印）。
 */
public class DouyinResolver {

    public static class Result {
        public String id = "";
        public String title = "";
        public String url = "";
        public long size;
    }

    private static final Pattern URL_P = Pattern.compile("https?://[\\w./?=&%#:@\\-]+");
    private static final Pattern ID_P = Pattern.compile("/(?:share/)?(?:video|note)/(\\d{6,})");

    public static String idOf(String input) {
        if (input == null) return null;
        Matcher m = ID_P.matcher(input);
        if (m.find()) return m.group(1);
        Matcher u = URL_P.matcher(input);
        if (u.find()) {
            try {
                String real = follow(u.group());
                Matcher m2 = ID_P.matcher(real);
                if (m2.find()) return m2.group(1);
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    public static Result resolve(String input, String cookie) throws Exception {
        String id = idOf(input);
        if (id == null) throw new Exception("这不是抖音视频链接（需要 v.douyin.com 或包含 /video/数字）");

        String page = get("https://www.iesdouyin.com/share/video/" + id + "/", cookie);
        Result r = parse(page);
        r.id = id;
        return r;
    }

    /** 可单测：只做页面解析 */
    static Result parse(String page) throws Exception {
        String json = findRouterData(page);
        if (json == null) throw new Exception("页面里没找到视频数据（可能需要登录或链接已失效）");

        Object root;
        try {
            root = MiniJson.parse(json);
        } catch (Throwable t) {
            throw new Exception("视频数据解析失败");
        }

        Result r = new Result();
        Map<String, Object> video = findVideoNode(root);
        if (video == null) throw new Exception("没找到这个视频（可能已删除）");

        String desc = findString(root, "desc");
        if (desc != null) r.title = desc;

        Map<String, Object> play = asMap(video.get("play_addr"));
        String u = firstUrl(play);
        if (u == null || u.isEmpty()) {
            Map<String, Object> dl = asMap(video.get("download_addr"));
            u = firstUrl(dl);
        }
        if (u == null || u.isEmpty()) throw new Exception("拿不到播放地址（可能是图文作品）");

        if (u.startsWith("//")) u = "https:" + u;
        u = u.replace("/playwm/", "/play/").replace("playwm", "play");
        r.url = u;

        Object sz = play.get("data_size");
        r.size = sz instanceof Number ? ((Number) sz).longValue() : 0;
        return r;
    }

    /** 在 JSON 树里找带 play_addr 的 video 节点 */
    @SuppressWarnings("unchecked")
    static Map<String, Object> findVideoNode(Object node) {
        if (node instanceof Map) {
            Map<String, Object> m = (Map<String, Object>) node;
            if (m.get("play_addr") instanceof Map && ((Map<?, ?>) m.get("play_addr")).containsKey("url_list")) {
                return m;
            }
            for (Object v : m.values()) {
                Map<String, Object> got = findVideoNode(v);
                if (got != null) return got;
            }
        } else if (node instanceof List) {
            for (Object v : (List<Object>) node) {
                Map<String, Object> got = findVideoNode(v);
                if (got != null) return got;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    static String findString(Object node, String key) {
        if (node instanceof Map) {
            Map<String, Object> m = (Map<String, Object>) node;
            Object v = m.get(key);
            if (v instanceof String && !((String) v).isEmpty()) return (String) v;
            for (Object c : m.values()) {
                String got = findString(c, key);
                if (got != null) return got;
            }
        } else if (node instanceof List) {
            for (Object c : (List<Object>) node) {
                String got = findString(c, key);
                if (got != null) return got;
            }
        }
        return null;
    }

    private static String firstUrl(Map<String, Object> addr) {
        Object list = addr.get("url_list");
        if (list instanceof List && !((List<Object>) list).isEmpty()) {
            Object u = ((List<Object>) list).get(0);
            return u == null ? null : String.valueOf(u);
        }
        return null;
    }

    /** 从页面里抠出 _ROUTER_DATA 的 JSON 文本 */
    static String findRouterData(String html) {
        int i = html.indexOf("_ROUTER_DATA");
        if (i >= 0) {
            int st = html.indexOf('{', i);
            if (st > 0) {
                int end = balanced(html, st);
                if (end > 0) return html.substring(st, end);
            }
        }
        // 老版本：<script id="RENDER_DATA" type="application/json">urlencoded</script>
        Matcher m = Pattern.compile("<script[^>]*id=\"RENDER_DATA\"[^>]*>(.*?)</script>", Pattern.DOTALL).matcher(html);
        if (m.find()) {
            try {
                return java.net.URLDecoder.decode(m.group(1), "UTF-8");
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static int balanced(String s, int start) {
        int d = 0;
        boolean inStr = false, esc = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inStr = false;
                continue;
            }
            if (c == '"') {
                inStr = true;
            } else if (c == '{') {
                d++;
            } else if (c == '}') {
                d--;
                if (d == 0) return i + 1;
            }
        }
        return -1;
    }

    private static String follow(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", MOBILE_UA);
        return c.getURL().toString();
    }

    private static final String MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";

    private static String get(String url, String cookie) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", MOBILE_UA);
        c.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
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

    private static List<Object> asList(Object o) {
        return o instanceof List ? (List<Object>) o : new ArrayList<Object>();
    }
}
