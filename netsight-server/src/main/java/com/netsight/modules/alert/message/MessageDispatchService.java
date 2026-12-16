package com.netsight.modules.alert.message;

import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.mapper.NotificationLogMapper;
import com.netsight.modules.alert.service.NotificationContactService;
import com.netsight.modules.message.client.MessagePlatformClient;
import com.netsight.modules.message.config.MessagePlatformProperties;
import com.netsight.modules.message.dto.PlatformMessageRequest;
import com.netsight.modules.message.dto.PlatformSendResult;
import com.netsight.modules.message.scene.LocalSceneException;
import com.netsight.modules.message.scene.SceneDefinition;
import com.netsight.modules.message.scene.SceneResolver;
import com.netsight.modules.message.scene.SceneVariables;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * 消息派发：NetSight 侧唯一的对外发送出口。
 * <p>职责只有四步：解析场景 → 投影变量 → 逐人调用平台 → 落发送日志。
 * 模板、渠道、渲染、限流、重试全部由外部消息平台承担，本地不再持有任何渠道凭证。
 * <ul>
 *     <li>一接收人一行日志；bizId 追加接收人指纹，保证平台幂等键逐人唯一；</li>
 *     <li>平台 code="0" 即视为已受理：SUCCESS/ACCEPTED/DUPLICATE 记成功，
 *         FAILED_RETRYABLE 也记成功但用 platform_status 标出"平台后台重试中"；</li>
 *     <li>场景未配置、变量缺失、接收人为空等本地问题不发起 HTTP，直接落失败日志。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageDispatchService {

    /** notification_log.channel_type 为 NOT NULL，接入外部平台后统一写该值。 */
    public static final String CHANNEL_TYPE_PLATFORM = "message_platform";

    private final SceneResolver sceneResolver;
    private final SceneVariables sceneVariables;
    private final MessagePlatformClient platformClient;
    private final MessagePlatformProperties properties;
    private final NotificationContactService contactService;
    private final NotificationLogMapper logMapper;
    private final ObjectMapper objectMapper;

    /**
     * 按业务类型派发到联系人（事件中心、工单派单链路）。
     */
    public List<NotificationLog> dispatch(MessageContext ctx, List<NotificationContact> contacts) {
        if (ctx == null) {
            return List.of();
        }
        SceneDefinition scene;
        try {
            scene = sceneResolver.resolveOrNull(ctx.getBizType());
        } catch (LocalSceneException e) {
            return List.of(recordFailure(ctx, null, e.getCode(), e.getMessage()));
        }
        if (scene == null) {
            return List.of(recordFailure(ctx, null, "LOCAL_SCENE_UNKNOWN",
                    "业务类型[" + ctx.getBizType() + "]未配置全局场景"));
        }
        return dispatch(ctx, scene, contacts);
    }

    /**
     * 已解析场景的派发（事件中心先校验场景再走去重，避免"去重键已写、场景未配置"导致永久不发）。
     */
    public List<NotificationLog> dispatch(MessageContext ctx, SceneDefinition scene, List<NotificationContact> contacts) {
        if (ctx == null || scene == null) {
            return List.of();
        }
        List<String> receivers = contactService.resolveReceiversByType(contacts, scene.getReceiveType());
        return send(ctx, scene, receivers);
    }

    /**
     * 直接派发（登录验证码、巡检通知等接收人已确定的链路）。
     */
    public List<NotificationLog> dispatchDirect(MessageContext ctx, List<String> receivers) {
        if (ctx == null) {
            return List.of();
        }
        SceneDefinition scene;
        try {
            scene = sceneResolver.resolveOrNull(ctx.getBizType());
        } catch (LocalSceneException e) {
            return List.of(recordFailure(ctx, null, e.getCode(), e.getMessage()));
        }
        if (scene == null) {
            return List.of(recordFailure(ctx, null, "LOCAL_SCENE_UNKNOWN",
                    "业务类型[" + ctx.getBizType() + "]未配置全局场景"));
        }
        return dispatchDirect(ctx, scene, receivers);
    }

    public List<NotificationLog> dispatchDirect(MessageContext ctx, SceneDefinition scene, List<String> receivers) {
        if (ctx == null || scene == null) {
            return List.of();
        }
        return send(ctx, scene, receivers);
    }

    /** 明确失败（规则未命中模板、接收人策略为空等），只落日志。 */
    public NotificationLog recordFailure(MessageContext ctx, SceneDefinition scene, String errorCode, String errorMsg) {
        NotificationLog entry = baseLog(ctx, scene, null);
        entry.setSuccess(0);
        entry.setErrorCode(errorCode);
        entry.setErrorMsg(errorMsg);
        entry.setContextJson(toJson(ctx.getVars()));
        logMapper.insert(entry);
        return entry;
    }

    private List<NotificationLog> send(MessageContext ctx, SceneDefinition scene, List<String> receivers) {
        List<String> targets = receivers == null ? List.of()
                : receivers.stream().filter(StringUtils::hasText).map(String::trim).distinct().toList();
        if (targets.isEmpty()) {
            String field = "OPENID".equals(scene.getReceiveType()) ? "微信openid" : "手机号";
            return List.of(recordFailure(ctx, scene, "LOCAL_NO_RECEIVER",
                    "场景[" + scene.getCode() + "]无可用接收人（缺" + field + "）"));
        }

        Map<String, Object> variables;
        try {
            variables = sceneVariables.project(ctx, scene);
        } catch (LocalSceneException e) {
            // 变量契约问题属于场景级配置错误，落 1 条即可，避免同一错误刷 N 行
            return List.of(recordFailure(ctx, scene, e.getCode(), e.getMessage()));
        }

        List<NotificationLog> logs = new ArrayList<>(targets.size());
        boolean fast = BizTypeRegistry.LOGIN_CODE.equals(ctx.getBizType());
        for (String receiver : targets) {
            logs.add(sendOne(ctx, scene, variables, receiver, fast));
        }
        return logs;
    }

    private NotificationLog sendOne(MessageContext ctx, SceneDefinition scene, Map<String, Object> variables,
                                    String receiver, boolean fast) {
        String bizId = scopedBizId(ctx.getBizId(), receiver);
        PlatformMessageRequest request = PlatformMessageRequest.builder()
                .sceneCode(scene.getCode())
                .bizId(bizId)
                .tenantId(ctx.getTenantId() == null ? null : String.valueOf(ctx.getTenantId()))
                .receiveType(scene.getReceiveType())
                .receiveValue(receiver)
                .variables(variables)
                .callbackUrl(properties.getCallbackUrl())
                .build();

        PlatformSendResult result = platformClient.send(request, fast);

        NotificationLog entry = baseLog(ctx, scene, receiver);
        entry.setBizId(bizId);
        entry.setSuccess(result.isAccepted() ? 1 : 0);
        entry.setErrorCode(result.getErrorCode());
        entry.setErrorMsg(result.getErrorMsg());
        // thirdPartyMsgId 存渠道侧回执（阿里云 bizId），供到渠道控制台对账；平台未回带时回退平台消息ID
        entry.setThirdPartyMsgId(StringUtils.hasText(result.getThirdPartyMsgId())
                ? result.getThirdPartyMsgId() : result.getMessageId());
        entry.setPlatformMessageId(result.getMessageId());
        entry.setPlatformStatus(result.getPlatformStatus());
        entry.setHttpStatus(result.getHttpStatus() == 0 ? null : result.getHttpStatus());
        entry.setCostTime(result.getCostMs());
        entry.setRetryCount(Math.max(0, result.getAttempts() - 1));
        entry.setPayloadJson(toJson(variables));
        entry.setRequestJson(toLogJson(request));
        entry.setResponseJson(result.getRawResponse());
        entry.setContextJson(toJson(ctx.getVars()));
        logMapper.insert(entry);

        if (!result.isAccepted()) {
            log.warn("消息平台发送失败 scene={} bizId={} receiver={} code={} http={} msg={}",
                    scene.getCode(), bizId, mask(receiver), result.getErrorCode(),
                    result.getHttpStatus(), result.getErrorMsg());
        } else if ("FAILED_RETRYABLE".equals(result.getPlatformStatus())) {
            log.warn("消息平台已受理但渠道失败，平台将重试 scene={} bizId={} messageId={} code={}",
                    scene.getCode(), bizId, result.getMessageId(), result.getErrorCode());
        } else if ("DUPLICATE".equals(result.getPlatformStatus())) {
            // 幂等命中：平台返回历史消息、不会重新发送；登录验证码等每次都是新消息的场景出现它说明 bizId 重复了
            log.warn("消息平台幂等命中（未重新发送）scene={} bizId={} messageId={}",
                    scene.getCode(), bizId, result.getMessageId());
        }
        return entry;
    }

    private NotificationLog baseLog(MessageContext ctx, SceneDefinition scene, String receiver) {
        NotificationLog entry = new NotificationLog();
        entry.setTenantId(ctx.getTenantId());
        entry.setBizType(ctx.getBizType());
        entry.setEventId(ctx.getEventId());
        entry.setEventType(ctx.getEventType());
        entry.setRuleId(ctx.getRuleId());
        entry.setRuleName(ctx.getRuleName());
        entry.setChannelType(CHANNEL_TYPE_PLATFORM);
        entry.setBizId(ctx.getBizId());
        entry.setSceneCode(scene == null ? null : scene.getCode());
        entry.setReceiveType(scene == null ? null : scene.getReceiveType());
        entry.setReceiver(mask(receiver));
        return entry;
    }

    /** bizId 追加接收人指纹：平台幂等键逐人唯一，重试时同一人仍复用同一键。 */
    private String scopedBizId(String bizId, String receiver) {
        String base = StringUtils.hasText(bizId) ? bizId : "netsight";
        String hash = sha256(receiver).substring(0, 8);
        String candidate = base + ":" + hash;
        if (candidate.length() <= 128) {
            return candidate;
        }
        return candidate.substring(0, 119) + ":" + hash;
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return Integer.toHexString(value == null ? 0 : value.hashCode());
        }
    }

    private String mask(String receiver) {
        if (receiver == null || receiver.length() < 7) {
            return "***";
        }
        return receiver.substring(0, 3) + "****" + receiver.substring(receiver.length() - 4);
    }

    /** 请求快照脱敏：日志里不落完整手机号/openid，只留可追溯的掩码 + 场景 + bizId。 */
    private String toLogJson(PlatformMessageRequest request) {
        Map<String, Object> snapshot = new java.util.LinkedHashMap<>();
        snapshot.put("sceneCode", request.getSceneCode());
        snapshot.put("bizId", request.getBizId());
        snapshot.put("tenantId", request.getTenantId());
        snapshot.put("receiveType", request.getReceiveType());
        snapshot.put("receiveValue", mask(request.getReceiveValue()));
        snapshot.put("variables", request.getVariables());
        return toJson(snapshot);
    }

    private String toJson(Object obj) {
        if (obj == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }
}
