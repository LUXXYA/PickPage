package com.dsh.pickpage;

import java.util.regex.Pattern;

/** 资源嗅探：判断一个请求地址是不是可下载的媒体 */
public class Sniffer {

    private static final Pattern MEDIA = Pattern.compile(
            "^.*\\.(mp4|m4v|webm|mov|mkv|flv|mp3|m4a|aac|flac|wav|m3u8)$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern SKIP = Pattern.compile(
            "^.*\\.(ts|m4s|jpg|jpeg|png|gif|webp|svg|css|js|woff2?|ttf|ico)$",
            Pattern.CASE_INSENSITIVE);

    public static String path(String url) {
        int q = url.indexOf('?');
        return q > 0 ? url.substring(0, q) : url;
    }

    public static boolean isMedia(String url) {
        if (url == null) return false;
        String p = path(url);
        if (SKIP.matcher(p).matches()) return false;
        return MEDIA.matcher(p).matches();
    }

    public static boolean isHls(String url) {
        return url != null && path(url).toLowerCase().endsWith(".m3u8");
    }

    public static String nameFor(String url, String fallback) {
        String p = path(url);
        int slash = p.lastIndexOf('/');
        String n = slash >= 0 ? p.substring(slash + 1) : p;
        if (n.isEmpty()) return fallback;
        try {
            return java.net.URLDecoder.decode(n, "UTF-8");
        } catch (Exception e) {
            return n;
        }
    }
}
