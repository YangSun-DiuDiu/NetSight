package com.netsight.gateway.video;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 录像回放 RTSP 地址策略。
 * <p>按厂商选择回放路径模板与时间编码；密码只在本类短暂参与 URL 构造，不写日志、不返回前端。</p>
 *
 * <p>时间口径：入参为设备本地时间；时区口径在现场联调时与 NVR 校准。</p>
 */
public final class PlaybackUrlBuilder {

    /** 海康 ISO8601：yyyyMMdd'T'HHmmss'Z' */
    private static final DateTimeFormatter HIK_ISO = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    /** 大华下划线本地时间：yyyy_MM_dd_HH_mm_ss */
    private static final DateTimeFormatter DAHUA_UNDER = DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss");

    private PlaybackUrlBuilder() {
    }

    /**
     * 构造回放 RTSP URL。
     *
     * @param endpoint      视频接入端点（厂商/主机/端口/通道/账号/路径）
     * @param profile       main / sub
     * @param plainPassword 解密后的明文密码，仅用于本次 URL 拼装
     * @param start         回放开始时间（本地时间，到秒）
     * @param end           回放结束时间（本地时间，到秒）
     * @return 回放 RTSP URL；端点无可用回放路径时返回 {@code null}
     */
    public static String build(VideoEndpoint endpoint, String profile, String plainPassword,
                               LocalDateTime start, LocalDateTime end) {
        if (endpoint == null || start == null || end == null) {
            return null;
        }
        boolean sub = "sub".equalsIgnoreCase(profile);
        String path = resolvePlaybackPath(endpoint, sub, start, end);
        if (path == null || path.isBlank()) {
            return null;
        }
        String userInfo = buildUserInfo(endpoint.getUsername(), plainPassword);
        return "rtsp://" + userInfo + endpoint.getHost() + ":" + endpoint.getPort() + path;
    }

    private static String resolvePlaybackPath(VideoEndpoint e, boolean sub,
                                              LocalDateTime start, LocalDateTime end) {
        String vendor = e.getVendor() == null ? "custom" : e.getVendor().toLowerCase();
        int ch = Math.max(1, e.getChannel());
        switch (vendor) {
            case "hikvision": {
                // track 编号：通道×100 +（子码流?2:1），与实况通道规则一致
                int code = ch * 100 + (sub ? 2 : 1);
                return "/Streaming/tracks/" + code
                        + "?starttime=" + HIK_ISO.format(start) + "&endtime=" + HIK_ISO.format(end);
            }
            case "dahua":
                return "/cam/playback?channel=" + ch + "&subtype=" + (sub ? 1 : 0)
                        + "&starttime=" + DAHUA_UNDER.format(start) + "&endtime=" + DAHUA_UNDER.format(end);
            case "uniview": {
                long es = start.atZone(ZoneId.systemDefault()).toEpochSecond();
                long ee = end.atZone(ZoneId.systemDefault()).toEpochSecond();
                return "/c" + ch + "/b" + es + "/e" + ee + "/replay";
            }
            default: {
                String tpl = sub ? e.getSubPath() : e.getMainPath();
                if (tpl == null || tpl.isBlank()) {
                    return null;
                }
                long es = start.atZone(ZoneId.systemDefault()).toEpochSecond();
                long ee = end.atZone(ZoneId.systemDefault()).toEpochSecond();
                return tpl.replace("{start}", String.valueOf(es)).replace("{end}", String.valueOf(ee));
            }
        }
    }

    private static String buildUserInfo(String username, String plainPassword) {
        if (username == null || username.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(encodeUserInfo(username));
        if (plainPassword != null && !plainPassword.isBlank()) {
            sb.append(':').append(encodeUserInfo(plainPassword));
        }
        sb.append('@');
        return sb.toString();
    }

    private static String encodeUserInfo(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
