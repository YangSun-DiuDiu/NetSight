package com.netsight.modules.system.service;

import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.modules.alert.channel.ChannelRegistry;
import com.netsight.modules.alert.channel.NotificationChannelSender;
import com.netsight.modules.alert.channel.SendRequest;
import com.netsight.modules.alert.channel.SendResult;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.message.BizTypeRegistry;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
import com.netsight.modules.alert.service.NotifyChannelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 真实短信验证码策略：随机 6 位验证码，优先走统一消息业务类型 {@code login_code} 派发；
 * 业务类型未配置模板行时回落既有系统通道实例直连旧路径，保证未配置新模板的环境不回归。
 *
 * <p>仅在非 dev/test profile 加载（含 staging/prod）；dev/test 由 {@link MockSmsCodeSender} 替代。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Profile("!dev & !test")
public class RealSmsCodeSender implements SmsCodeSender {

    private final NotifyChannelService notifyChannelService;
    private final ChannelRegistry channelRegistry;
    private final StringRedisTemplate redisTemplate;
    private final MessageDispatchService dispatchService;

    /** 生产模式登录短信通道实例名（渠道管理里的实例名称） */
    @Value("${netsight.sms.login-channel-name:平台登录认证}")
    private String loginChannelName = "平台登录认证";

    /** 该通道实例所属租户（登录前无租户上下文，固定超管租户） */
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
        MessageContext ctx = MessageContext.builder(BizTypeRegistry.LOGIN_CODE, loginTenantId, phone)
                .put("code", code)
                .put("expire_minutes", String.valueOf(expireMinutes))
                .put("phone_masked", maskPhone(phone))
                .build();
        List<NotificationLog> logs = dispatchService.dispatchDirect(ctx, List.of(phone));

        boolean anySuccess = logs != null && logs.stream()
                .anyMatch(l -> l.getSuccess() != null && l.getSuccess() == 1);
        if (anySuccess) {
            log.info("登录短信已发送 phone={}", maskPhone(phone));
            return;
        }

        // 兼容兜底：业务类型无任何模板行（仅一条「缺模板」失败日志）时，回落旧通道实例直连
        if (logs == null || logs.isEmpty() || onlyMissingTemplate(logs)) {
            log.warn("未配置 login_code 模板，回落旧通道实例 phone={}", maskPhone(phone));
            legacySend(phone, code, redisKey);
            return;
        }

        // 有模板行但全部失败（待配置/渲染失败/通道异常）：沿用旧失败语义，清验证码并抛异常
        redisTemplate.delete(redisKey);
        String msg = firstErrorMsg(logs);
        log.error("登录短信发送失败 phone={} err={}", phone, msg);
        throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "短信发送失败：" + msg);
    }

    /**
     * 旧路径兜底：按系统通道实例名解析短信通道 → 直连发送器。
     * 保留原有失败语义：通道缺失 / 实现未加载 / 发送失败均删除 redisKey 并抛 ServiceException。
     */
    private void legacySend(String phone, String code, String redisKey) {
        Map<String, Object> ch = notifyChannelService.resolveSystemChannel(loginChannelName, loginTenantId);
        if (ch == null) {
            redisTemplate.delete(redisKey);
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "登录短信通道未配置（实例：" + loginChannelName + "），请联系管理员");
        }
        NotificationChannelSender sender = channelRegistry.get((String) ch.get("channelType"));
        if (sender == null) {
            redisTemplate.delete(redisKey);
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "短信通道实现未加载");
        }
        SendRequest request = SendRequest.builder()
                .receiverList(List.of(phone))
                .contentVars(Map.of("code", code))
                .channelConfig((Map<String, Object>) ch.get("config"))
                .build();
        SendResult result = sender.send(request);
        if (result == null || !result.isSuccess()) {
            redisTemplate.delete(redisKey);
            String msg = result == null ? "未知错误" : result.getErrorMsg();
            log.error("登录短信发送失败 phone={} err={}", phone, msg);
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "短信发送失败：" + msg);
        }
        log.info("登录短信已发送 phone={} bizId={}", phone, result.getThirdPartyMsgId());
    }

    /** 是否全部为「缺模板」类失败日志（业务类型未绑定通道模板行）。 */
    private boolean onlyMissingTemplate(List<NotificationLog> logs) {
        return logs.stream().allMatch(l -> l.getErrorMsg() != null && l.getErrorMsg().contains("缺模板"));
    }

    /** 取第一条非空失败原因；缺失兜底「未知错误」。 */
    private String firstErrorMsg(List<NotificationLog> logs) {
        return logs.stream()
                .map(NotificationLog::getErrorMsg)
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
