package com.eric.tool.sms;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** 把验证码 POST 到自己 VPS 上的中转服务（源码在 server/relay.py），给 agent 读 */
public final class Relay {

    /** 广播最多能占 10 秒，连接和读取各给 3 秒，剩下的交给 RelayJob 重试 */
    private static final int TIMEOUT_MS = 3000;

    private Relay() {
    }

    /** @param id 同一条短信重试时保持不变，服务端靠它去重 */
    public static String form(String id, String code, String from, String text, long time) {
        return "id=" + enc(id) + "&code=" + enc(code) + "&from=" + enc(from)
                + "&text=" + enc(text) + "&time=" + time;
    }

    /** 成功返回 null，失败返回给人看的原因。不能在主线程调用。 */
    public static String send(String baseUrl, String form) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(baseUrl + "/push").openConnection();
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            byte[] body = form.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(body.length);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream out = c.getOutputStream()) {
                out.write(body);
            }
            int status = c.getResponseCode();
            if (status == 200) return null;
            return status == 404 ? "地址不对（404）" : "服务器返回 " + status;
        } catch (IOException | RuntimeException e) {
            return "连不上服务器（" + e.getClass().getSimpleName() + "）";
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 去掉首尾空白和结尾的斜杠；不是 http(s) 地址返回空串 */
    public static String cleanUrl(String url) {
        String s = url == null ? "" : url.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.matches("https?://[^/\\s]+/\\S+") ? s : "";
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }
}
