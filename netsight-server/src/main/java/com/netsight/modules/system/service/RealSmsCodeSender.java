package com.netsight.modules.system.service;

import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.message.BizTypeRegistry;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 真实短信验证码策略：随机 6 位验证码，走外部消息平台 {@code AUTH_SMS_CODE} 场景。
 * <p>本类不再持有任何短信渠道实例或模板：渠道、模板、限流、重试都在平台侧。
 * <p>前台链路只尝试 1 次、读超时 5s；平台受理（含 FAILED_RETRYABLE 后台重试）即放行。
 * <p>仅在非 dev/test profile 加载；dev/test 由 {@link MockSmsCodeSender} 替代。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Profile("!dev & !test")
public class RealSmsCodeSender implements SmsCodeSender {

    private final StringRedisTemplate redisTemplate;
    private final MessageDispatchService dispatchService;

    /** 登录前无租户上下文，固定超管租户（仅用于平台侧溯源） */
    @Value("${netsight.sms.login-tenant-id:1}")
    private Long loginTenantId = 1L;

    /** 验证码有效期（分钟），与 AuthService 的验证码有效期配置保持一致 */
    @Value("${netsight.sms.expire-minutes:5}")
    private long expireMinutes = 5;

    @Override
    public String generateCode() {
        return String.format("%06d", ThreadLocalRandom.current().nextInt(1000000));
    }

    @Override
    public void send(String phone, String code, String redisKey) {
        // bizId 必须每次唯一：平台按 bizId 幂等，若固定用手机号，后续请求会命中 DUPLICATE 直接返回旧消息而不发短信
        String uniqueBizId = phone + ":" + System.currentTimeMillis() + ":"
                + UUID.randomUUID().toString().substring(0, 8);
        MessageContext ctx = MessageContext.builder(BizTypeRegistry.LOGIN_CODE, loginTenantId, uniqueBizId)
                .put("code", code)
                .put("expire_minutes", String.valueOf(expireMinutes))
                .put("phone_masked", maskPhone(phone))
                .build();
        List<NotificationLog> logs = dispatchService.dispatchDirect(ctx, List.of(phone));

        boolean accepted = logs != null && logs.stream()
                .anyMatch(l -> l.getSuccess() != null && l.getSuccess() == 1);
        if (accepted) {
            log.info("登录验证码已提交消息平台 phone={}", maskPhone(phone));
            return;
        }

        redisTemplate.delete(redisKey);
        String msg = firstErrorMsg(logs);
        log.error("登录验证码发送失败 phone={} err={}", phone, msg);
        throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "短信发送失败：" + msg);
    }

    /** 取第一条非空失败原因；缺失兜底「未知错误」。 */
    private String firstErrorMsg(List<NotificationLog> logs) {
        if (logs == null || logs.isEmpty()) {
            return "消息平台未返回结果";
        }
        return logs.stream()
                .map(l -> StringUtils.hasText(l.getErrorMsg()) ? l.getErrorMsg() : l.getErrorCode())
                .filter(StringUtils::hasText)
                .findFirst()
                .orElse("未知错误");
    }

    /** 手机号脱敏：138****8000；长度不足 7 位原样返回。 */
    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return phone == null ? "" : phone;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    @Override
    public int rateLimitSeconds() {
        return 60;
    }
}
