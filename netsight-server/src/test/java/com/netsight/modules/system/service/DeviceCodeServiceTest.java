package com.netsight.modules.system.service;

import com.netsight.modules.system.mapper.DeviceMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeviceCodeServiceTest {

    private final DeviceMapper deviceMapper = mock(DeviceMapper.class);
    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
    private final DeviceCodeService service = new DeviceCodeService(deviceMapper, redisTemplate);

    @Test
    @SuppressWarnings("unchecked")
    void generatesTenantPrefixedShortCodeWithDailySequence() {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.increment(anyString())).thenReturn(7L);
        when(deviceMapper.selectCount(any())).thenReturn(0L);

        String day = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMdd"));
        assertEquals("34-DV" + day + "0007", service.generate(34L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void fallsBackToRandomSuffixWhenRedisFails() {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.increment(anyString())).thenThrow(new RuntimeException("redis down"));
        when(deviceMapper.selectCount(any())).thenReturn(0L);

        String code = service.generate(34L);
        assertTrue(code.matches("34-DV\\d{10}"), "unexpected code: " + code);
        assertTrue(code.length() == 15);
    }
}