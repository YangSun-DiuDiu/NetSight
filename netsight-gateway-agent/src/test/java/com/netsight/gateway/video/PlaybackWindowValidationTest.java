package com.netsight.gateway.video;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 回放区间校验单测：起止颠倒、未来时间、超 24 小时上限、合法区间放行。
 * 不依赖 ZLM / HTTP。
 */
class PlaybackWindowValidationTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 3, 11, 0, 0);

    @Test
    void reversedStartEndRejected() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 3, 11, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 3, 10, 0, 0);
        assertThrows(VideoSessionService.VideoException.class,
                () -> VideoSessionService.validatePlaybackWindow(start, end, NOW));
    }

    @Test
    void futureEndRejected() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 3, 10, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 3, 12, 0, 0);
        assertThrows(VideoSessionService.VideoException.class,
                () -> VideoSessionService.validatePlaybackWindow(start, end, NOW));
    }

    @Test
    void windowLongerThan24hRejected() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 2, 10, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 3, 11, 0, 0);
        assertThrows(VideoSessionService.VideoException.class,
                () -> VideoSessionService.validatePlaybackWindow(start, end, NOW));
    }

    @Test
    void validWindowAccepted() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 3, 10, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 3, 10, 30, 0);
        assertDoesNotThrow(() -> VideoSessionService.validatePlaybackWindow(start, end, NOW));
    }

    @Test
    void nullEndpointsRejected() {
        assertThrows(VideoSessionService.VideoException.class,
                () -> VideoSessionService.validatePlaybackWindow(null, null, NOW));
    }
}
