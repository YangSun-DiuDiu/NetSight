package com.netsight.gateway.video;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 回放 RTSP URL 拼装单测：三品牌路径模板 + 时间编码 + 凭据编码。
 * 不依赖 ZLM / HTTP，纯策略校验。
 */
class PlaybackUrlBuilderTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 3, 10, 0, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 12, 3, 11, 0, 0);

    private VideoEndpoint endpoint(String vendor, String mainPath, String subPath) {
        VideoEndpoint e = new VideoEndpoint();
        e.setVendor(vendor);
        e.setHost("10.0.0.11");
        e.setPort(554);
        e.setChannel(1);
        e.setUsername("admin");
        e.setMainPath(mainPath);
        e.setSubPath(subPath);
        return e;
    }

    @Test
    void hikvisionMainTrackIso8601() {
        VideoEndpoint e = endpoint("hikvision", null, null);
        String url = PlaybackUrlBuilder.build(e, "main", "123456", START, END);
        assertEquals(
                "rtsp://admin:123456@10.0.0.11:554/Streaming/tracks/101"
                        + "?starttime=20261203T100000Z&endtime=20261203T110000Z",
                url);
    }

    @Test
    void hikvisionSubTrack() {
        VideoEndpoint e = endpoint("hikvision", null, null);
        String url = PlaybackUrlBuilder.build(e, "sub", "123456", START, END);
        assertEquals(
                "rtsp://admin:123456@10.0.0.11:554/Streaming/tracks/102"
                        + "?starttime=20261203T100000Z&endtime=20261203T110000Z",
                url);
    }

    @Test
    void dahuaMainUnderscoreLocalTime() {
        VideoEndpoint e = endpoint("dahua", null, null);
        String url = PlaybackUrlBuilder.build(e, "main", "123456", START, END);
        assertEquals(
                "rtsp://admin:123456@10.0.0.11:554/cam/playback"
                        + "?channel=1&subtype=0"
                        + "&starttime=2026_12_03_10_00_00&endtime=2026_12_03_11_00_00",
                url);
    }

    @Test
    void dahuaSubTypeOne() {
        VideoEndpoint e = endpoint("dahua", null, null);
        String url = PlaybackUrlBuilder.build(e, "sub", "123456", START, END);
        assertEquals(
                "rtsp://admin:123456@10.0.0.11:554/cam/playback"
                        + "?channel=1&subtype=1"
                        + "&starttime=2026_12_03_10_00_00&endtime=2026_12_03_11_00_00",
                url);
    }

    @Test
    void univiewEpochSecond() {
        VideoEndpoint e = endpoint("uniview", null, null);
        String url = PlaybackUrlBuilder.build(e, "main", "123456", START, END);
        long es = START.atZone(ZoneId.systemDefault()).toEpochSecond();
        long ee = END.atZone(ZoneId.systemDefault()).toEpochSecond();
        assertEquals("rtsp://admin:123456@10.0.0.11:554/c1/b" + es + "/e" + ee + "/replay", url);
    }

    @Test
    void customPlaceholderReplacedWithEpoch() {
        VideoEndpoint e = endpoint("custom", "/live/c1/{start}/{end}", null);
        String url = PlaybackUrlBuilder.build(e, "main", "123456", START, END);
        long es = START.atZone(ZoneId.systemDefault()).toEpochSecond();
        long ee = END.atZone(ZoneId.systemDefault()).toEpochSecond();
        assertEquals("rtsp://admin:123456@10.0.0.11:554/live/c1/" + es + "/" + ee, url);
    }

    @Test
    void customNoPathReturnsNull() {
        VideoEndpoint e = endpoint("custom", null, null);
        assertNull(PlaybackUrlBuilder.build(e, "main", "123456", START, END));
    }

    @Test
    void credentialWithSpaceIsEncoded() {
        VideoEndpoint e = endpoint("hikvision", null, null);
        e.setUsername("admin user");
        String url = PlaybackUrlBuilder.build(e, "main", "pass word", START, END);
        assertEquals(
                "rtsp://admin%20user:pass%20word@10.0.0.11:554/Streaming/tracks/101"
                        + "?starttime=20261203T100000Z&endtime=20261203T110000Z",
                url);
    }
}
