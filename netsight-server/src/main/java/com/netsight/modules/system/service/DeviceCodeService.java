package com.netsight.modules.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.netsight.common.exception.ServiceException;
import com.netsight.modules.system.entity.Device;
import com.netsight.modules.system.mapper.DeviceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 设备业务编码生成器。
 *
 * <p>格式与工单编号保持一致：{@code {租户ID}-DV{yyMMdd}{4位日内序号}}，
 * 例如租户 34 在 2026-12-19 的第 1 台设备 → {@code 34-DV2612190001}。
 * 租户内按日递增，Redis INCR 原子发号；Redis 异常时降级为 4 位随机数并查库去重。
 * 历史长编码（{@code DEV-GW...} / {@code DEV+时间戳}）不迁移，新老格式共存。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceCodeService {

    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyMMdd");
    private static final String SEQ_PREFIX = "netsight:dv:seq:";
    private static final long SEQ_TTL_HOURS = 48L;
    private static final int MAX_RETRY = 5;

    private final DeviceMapper deviceMapper;
    private final StringRedisTemplate redisTemplate;

    public String generate(Long tenantId) {
        String tenantPart = tenantId == null ? "0" : tenantId.toString();
        String day = LocalDateTime.now().format(DAY_FMT);
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            long seq = nextSeq(tenantId, day);
            String code = tenantPart + "-DV" + day + String.format("%04d", seq);
            Long exists = deviceMapper.selectCount(new LambdaQueryWrapper<Device>()
                    .eq(Device::getTenantId, tenantId)
                    .eq(Device::getDeviceCode, code));
            if (exists == null || exists == 0L) {
                return code;
            }
            log.warn("设备编码[{}]已存在，第 {} 次重新发号（tenantId={}）", code, attempt, tenantId);
        }
        throw new ServiceException(500, "设备编码生成冲突，请稍后重试");
    }

    private long nextSeq(Long tenantId, String day) {
        String key = SEQ_PREFIX + tenantId + ":" + day;
        try {
            Long seq = redisTemplate.opsForValue().increment(key);
            if (seq != null && seq > 0L) {
                if (seq == 1L) {
                    redisTemplate.expire(key, Duration.ofHours(SEQ_TTL_HOURS));
                }
                return seq;
            }
        } catch (Exception e) {
            log.warn("设备编码序列 Redis 自增失败，降级随机后缀 key={}: {}", key, e.getMessage());
        }
        return ThreadLocalRandom.current().nextInt(1000, 10000);
    }
}