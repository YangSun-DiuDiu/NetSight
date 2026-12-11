package com.netsight.modules.alert.message;

import com.netsight.modules.alert.channel.ChannelRegistry;
import com.netsight.modules.alert.channel.NotificationChannelSender;
import com.netsight.modules.alert.channel.RecipientResult;
import com.netsight.modules.alert.channel.SendRequest;
import com.netsight.modules.alert.channel.SendResult;
import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationLogMapper;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.render.MessageRenderException;
import com.netsight.modules.alert.message.render.MessageRenderer;
import com.netsight.modules.alert.message.render.RenderedMessage;
import com.netsight.modules.alert.service.NotifyChannelService;
import com.netsight.modules.alert.service.NotificationContactService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 消息派发核心：把 {@link MessageContext} → 模板解析 → 渲染 → 既有发送器 → 发送日志快照串成一条可复用链路。
 * <p>1:1:1 收口后一个业务类型对应一条模板行、一个渠道实例；本服务是规则触发与业务动作触发的唯一派发入口。
 * <ul>
 *     <li>模板缺失 / 待运营配置 / 渲染异常 / 通道未注册 四类失败均落失败日志，且不调用发送器；</li>
 *     <li>成功路径日志保留 bizType、payloadJson（渲染产物快照）、contextJson（变量上下文快照）；</li>
 *     <li>逐人发送通道（recipientResults 非空）不在通道层整批重试；可重试失败按配置间隔重试。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageDispatchService {

    private final MessageTemplateResolver templateResolver;
    private final MessageRendererRegistry rendererRegistry;
    private final ChannelRegistry channelRegistry;
    private final NotifyChannelService notifyChannelService;
    private final NotificationContactService contactService;
    private final NotificationLogMapper logMapper;
    private final ObjectMapper objectMapper;
    private final NotificationTemplateMapper templateMapper;

    /** 失败重试间隔（ms），逗号分隔，如 1000,2000,3000；解析失败回退默认间隔。 */
    @Value("${netsight.alert.retry-intervals:1000,2000,3000}")
    private String retryIntervals;

    /**
     * 未触达任何通道的失败日志占位 channel_type。
     * notification_log.channel_type 为 NOT NULL 且无默认值，缺模板/通道解析失败等场景
     * 没有真实通道可写，用 "none" 占位保证 INSERT 成功；前端日志页展示为"未绑定渠道"。
     */
    private static final String CHANNEL_TYPE_NONE = "none";

    /**
     * 按业务类型派发：取该租户该业务绑定渠道实例的唯一启用模板行，单次发送。
     * 模板行由业务编码（template_code）解析，通道实例从模板行 channel_id 解析；
     * 模板族类型与实例类型不一致时落失败日志，不猜路由。
     */
    public List<NotificationLog> dispatchByBizType(MessageContext ctx, List<NotificationContact> contacts) {
        if (ctx == null) {
            return new ArrayList<>();
        }
        List<NotificationContact> safeContacts = contacts == null ? List.of() : contacts;
        List<NotificationLog> logs = new ArrayList<>();
        NotificationTemplate tpl =
                templateMapper.selectBoundTemplate(ctx.getTenantId(), ctx.getBizType());
        if (tpl == null || tpl.getChannelId() == null) {
            logs.add(missingTemplateLog(ctx));
            return logs;
        }
        logs.addAll(dispatchWithTemplate(ctx, tpl, safeContacts));
        return logs;
    }

    /**
     * 按调用方已确定的模板行派发（事件中心按规则 templateId 加载后走此入口）。
     * 校验模板绑定实例 → 解析通道 → 族一致性 → 基线合并 → 单通道发送写日志，全程只发一次。
     */
    public List<NotificationLog> dispatchWithTemplate(MessageContext ctx, NotificationTemplate tpl,
                                                     List<NotificationContact> contacts) {
        List<NotificationLog> logs = new ArrayList<>();
        if (ctx == null) {
            // 无上下文无法落日志（baseLog 依赖 ctx 租户），直接返回空列表，避免 NPE
            return logs;
        }
        if (tpl == null || tpl.getChannelId() == null) {
            logs.add(missingTemplateLog(ctx));
            return logs;
        }
        List<NotificationContact> safeContacts = contacts == null ? List.of() : contacts;
        Long channelId = tpl.getChannelId();
        String family = tpl.getChannelType();
        Map<String, Object> ch = resolveBoundChannel(ctx, family, channelId, logs);
        if (ch == null) {
            return logs;
        }
        String instanceType = String.valueOf(ch.get("channelType"));
        if (!familyMatches(family, instanceType)) {
            logs.add(failLog(ctx, instanceType, channelId,
                    "模板通道类型[" + family + "]与通道实例类型[" + instanceType + "]不一致，拒绝派发"));
            return logs;
        }
        NotificationTemplate merged = templateResolver.mergeWithBaseline(tpl);
        logs.add(dispatchOneChannelWithTemplate(ctx, safeContacts, ch, instanceType, channelId, null, merged));
        return logs;
    }

    /** 规则绑定模板缺失/失效等场景：落一条失败日志，不调用发送器。 */
    public NotificationLog recordFailure(MessageContext ctx, String errorMsg) {
        return failLog(ctx, null, null, errorMsg);
    }

    /**
     * 直接派发（供登录验证码等场景）：模板解析与 {@link #dispatchByBizType} 相同，
     * 接收人由入参显式给出，不查联系人、不做跨通道地址解析。
     *
     * @param ctx       统一消息上下文
     * @param receivers 显式接收人列表（手机号 / OpenID 等）
     * @return 发送日志；无可用模板行时返回 1 条 success=0 失败日志
     */
    public List<NotificationLog> dispatchDirect(MessageContext ctx, List<String> receivers) {
        if (ctx == null) {
            return new ArrayList<>();
        }
        List<String> safeReceivers = receivers == null ? List.of() : receivers;
        List<NotificationLog> logs = new ArrayList<>();
        NotificationTemplate tpl =
                templateMapper.selectBoundTemplate(ctx.getTenantId(), ctx.getBizType());
        if (tpl == null || tpl.getChannelId() == null) {
            logs.add(missingTemplateLog(ctx));
            return logs;
        }
        Long channelId = tpl.getChannelId();
        String family = tpl.getChannelType();
        Map<String, Object> ch = resolveBoundChannel(ctx, family, channelId, logs);
        if (ch == null) {
            return logs;
        }
        String instanceType = String.valueOf(ch.get("channelType"));
        if (!familyMatches(family, instanceType)) {
            logs.add(failLog(ctx, instanceType, channelId,
                    "模板通道类型[" + family + "]与通道实例类型[" + instanceType + "]不一致，拒绝派发"));
            return logs;
        }
        NotificationTemplate merged = templateResolver.mergeWithBaseline(tpl);
        logs.add(dispatchOneChannelWithTemplate(ctx, List.of(), ch, instanceType, channelId, safeReceivers, merged));
        return logs;
    }

    /**
     * 单通道编排链路（模板行已由调用方解析好并透传）。
     * <p>业务/直派链路不再按实例类型二次查询模板，避免族类型（sms）与实例类型（aliyun_sms）
     * 混存时误落「缺模板」；模板行仅经基线行做字段兜底合并。
     */
    private NotificationLog dispatchOneChannelWithTemplate(MessageContext ctx, List<NotificationContact> contacts,
                                                            Map<String, Object> ch, String channelType,
                                                            Long channelId, List<String> receiverOverride,
                                                            NotificationTemplate template) {
        @SuppressWarnings("unchecked")
        Map<String, Object> config = ch != null && ch.get("config") instanceof Map<?, ?> map
                ? (Map<String, Object>) map : null;

        // 1. 模板解析：无模板直接落失败日志，不调用发送器
        if (template == null) {
            NotificationLog fail = baseLog(ctx, channelType, channelId);
            fail.setSuccess(0);
            fail.setErrorMsg("缺模板: " + ctx.getBizType() + "/" + channelType);
            fail.setContextJson(toJson(ctx.getVars()));
            logMapper.insert(fail);
            return fail;
        }
        // 模板待运营配置：禁止发送，落日志后跳过
        if (template.getNeedsConfig() != null && template.getNeedsConfig() == 1) {
            NotificationLog fail = baseLog(ctx, channelType, channelId);
            fail.setSuccess(0);
            fail.setErrorMsg("模板待运营配置: " + ctx.getBizType());
            fail.setContextJson(toJson(ctx.getVars()));
            logMapper.insert(fail);
            return fail;
        }

        // 2. 渲染：渲染异常落失败日志，不调用发送器
        MessageRenderer renderer = rendererRegistry.resolve(template);
        RenderedMessage rendered;
        try {
            rendered = renderer.render(ctx, template, config);
        } catch (MessageRenderException e) {
            NotificationLog fail = baseLog(ctx, channelType, channelId);
            fail.setSuccess(0);
            fail.setErrorMsg("渲染失败: " + e.getMessage());
            fail.setContextJson(toJson(ctx.getVars()));
            logMapper.insert(fail);
            return fail;
        }

        // 3. 取发送器：通道未注册落失败日志，不调用发送器
        NotificationChannelSender sender;
        try {
            sender = channelRegistry.get(channelType);
        } catch (Exception e) {
            NotificationLog fail = baseLog(ctx, channelType, channelId);
            fail.setSuccess(0);
            fail.setErrorMsg("通道未注册: " + channelType);
            fail.setPayloadJson(toJson(rendered.getPayload()));
            fail.setContextJson(toJson(ctx.getVars()));
            logMapper.insert(fail);
            return fail;
        }

        // 4. 组装统一发送请求；接收人优先取显式覆盖（dispatchDirect），否则按通道从联系人解析
        List<String> receivers = receiverOverride != null
                ? receiverOverride
                : contactService.resolveReceiversByChannel(contacts, channelType, appIdOf(config));
        // 变量补 camelCase 只读别名：snake_case 权威，兼容存量模板字面 {{deviceName}} 取值
        Map<String, Object> contentVars = MessageVars.withCamelAliases(ctx.getVars());
        Map<String, Object> extra = new HashMap<>();
        if (ctx.getJumpUrl() != null && !ctx.getJumpUrl().isBlank()) {
            extra.put("jumpUrl", ctx.getJumpUrl());
        }
        SendRequest request = SendRequest.builder()
                .receiverList(receivers)
                .contentVars(contentVars)
                .content(rendered.getContent())
                .channelId(channelId)
                .bizId(ctx.getBizId())
                .tenantId(ctx.getTenantId())
                .extra(extra)
                .channelConfig(config)
                .payload(rendered.getPayload())
                .build();

        // 5. 发送并按既有规则重试
        RetryOutcome outcome = sendWithRetry(sender, request);
        SendResult result = outcome.result();

        // 6. 写发送日志快照
        NotificationLog logEntry = baseLog(ctx, channelType, channelId);
        logEntry.setReceiversJson(toJson(receivers));
        logEntry.setContent(contentOf(result, rendered));
        logEntry.setSuccess(result.isSuccess() ? 1 : 0);
        logEntry.setErrorMsg(result.getErrorMsg());
        logEntry.setThirdPartyMsgId(result.getThirdPartyMsgId());
        logEntry.setTemplateId(result.getTemplateId() != null
                ? result.getTemplateId() : rendered.getTemplateId());
        if (result.getRecipientResults() != null) {
            logEntry.setRecipientResultsJson(toJson(result.getRecipientResults()));
        }
        logEntry.setCostTime(result.getCostTime());
        logEntry.setRetryCount(result.getRecipientResults() == null
                ? outcome.retryCount() : maxRecipientRetry(result.getRecipientResults()));
        logEntry.setPayloadJson(toJson(rendered.getPayload()));
        logEntry.setContextJson(toJson(ctx.getVars()));
        logMapper.insert(logEntry);
        return logEntry;
    }

    /** 发送 + 失败重试：逐人发送通道不在通道层整批重试；中断时恢复中断标记并退出。 */
    private RetryOutcome sendWithRetry(NotificationChannelSender sender, SendRequest request) {
        int[] intervals = parseIntervals();
        SendResult result = sender.send(request);
        int retry = 0;
        while (!result.isSuccess() && result.isRetryable() && result.getRecipientResults() == null
                && retry < intervals.length) {
            retry++;
            log.warn("通道[{}]发送失败，第{}次重试: {}", sender.getChannelType(), retry, result.getErrorMsg());
            try {
                Thread.sleep(intervals[retry - 1]);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            result = sender.send(request);
        }
        if (!result.isSuccess()) {
            log.error("通道[{}]发送最终失败: {}", sender.getChannelType(), result.getErrorMsg());
        }
        return new RetryOutcome(result, retry);
    }

    /** 解析重试间隔配置；解析失败回退默认 1000/2000/3000ms。 */
    private int[] parseIntervals() {
        try {
            String[] parts = retryIntervals.split(",");
            int[] intervals = new int[parts.length];
            for (int i = 0; i < parts.length; i++) {
                intervals[i] = Integer.parseInt(parts[i].trim());
            }
            return intervals;
        } catch (Exception e) {
            return new int[]{1000, 2000, 3000};
        }
    }

    private NotificationLog baseLog(MessageContext ctx, String channelType, Long channelId) {
        NotificationLog logEntry = new NotificationLog();
        logEntry.setTenantId(ctx.getTenantId());
        logEntry.setBizType(ctx.getBizType());
        // 事件/规则快照：事件驱动链路透传，登录验证码/人工派单等链路为 null（与历史日志口径一致）
        logEntry.setEventId(ctx.getEventId());
        logEntry.setEventType(ctx.getEventType());
        logEntry.setRuleId(ctx.getRuleId());
        logEntry.setRuleName(ctx.getRuleName());
        // 缺模板/通道未绑定等场景 channelType 为 null，而表列 NOT NULL 无默认值，统一兜底为 none
        logEntry.setChannelType(StringUtils.hasText(channelType) ? channelType : CHANNEL_TYPE_NONE);
        logEntry.setChannelId(channelId);
        logEntry.setBizId(ctx.getBizId());
        return logEntry;
    }

    /** 解析模板绑定的通道实例；不存在/禁用/跨租户时向 logs 追加失败日志并返回 null。 */
    private Map<String, Object> resolveBoundChannel(MessageContext ctx, String family, Long channelId,
                                                     List<NotificationLog> logs) {
        List<Map<String, Object>> channels;
        try {
            channels = notifyChannelService.resolveChannels(List.of(channelId), ctx.getTenantId());
        } catch (Exception e) {
            logs.add(failLog(ctx, family, channelId, "通道实例不存在或已禁用: " + channelId));
            return null;
        }
        if (channels == null || channels.isEmpty()) {
            logs.add(failLog(ctx, family, channelId, "通道实例不存在或已禁用: " + channelId));
            return null;
        }
        return channels.get(0);
    }

    /**
     * 模板族类型（sms/wechat/pushplus）与通道实例类型（aliyun_sms/wechat_mp 等）一致性判断。
     * 统一复用 {@link MessageRendererRegistry#familyOf(String)} 的归一化规则，避免与渲染器路由口径漂移；
     * 不一致时不猜路由，按失败日志处理。
     */
    private boolean familyMatches(String family, String instanceType) {
        String familyOfTemplate = MessageRendererRegistry.familyOf(family);
        String familyOfInstance = MessageRendererRegistry.familyOf(instanceType);
        return familyOfTemplate != null && familyOfTemplate.equals(familyOfInstance);
    }

    /** 缺模板失败日志：业务类型/通道未绑定，不调用任何 Sender。 */
    private NotificationLog missingTemplateLog(MessageContext ctx) {
        NotificationLog fail = baseLog(ctx, null, null);
        fail.setSuccess(0);
        fail.setErrorMsg("缺模板: " + ctx.getBizType() + "/通道未绑定");
        fail.setContextJson(toJson(ctx.getVars()));
        logMapper.insert(fail);
        return fail;
    }

    /** 通用失败日志落库（success=0，不含 payload 快照）。 */
    private NotificationLog failLog(MessageContext ctx, String channelType, Long channelId, String errorMsg) {
        NotificationLog fail = baseLog(ctx, channelType, channelId);
        fail.setSuccess(0);
        fail.setErrorMsg(errorMsg);
        fail.setContextJson(toJson(ctx.getVars()));
        logMapper.insert(fail);
        return fail;
    }

    private String contentOf(SendResult result, RenderedMessage rendered) {
        if (result != null && result.getRenderedContent() != null
                && !result.getRenderedContent().isBlank()) {
            return result.getRenderedContent();
        }
        if (rendered != null && rendered.getContent() != null) {
            return rendered.getContent();
        }
        return "";
    }

    private int maxRecipientRetry(List<RecipientResult> results) {
        int max = 0;
        for (RecipientResult r : results) {
            if (r.getRetryCount() > max) {
                max = r.getRetryCount();
            }
        }
        return max;
    }

    private String appIdOf(Map<String, Object> config) {
        if (config == null) {
            return null;
        }
        Object appId = config.get("appId");
        return appId == null ? null : String.valueOf(appId);
    }

    /** JSON 序列化；异常按语义容错：字典/对象回退 "{}"，列表/其他回退 "[]"。 */
    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return obj instanceof Map ? "{}" : "[]";
        }
    }

    /** 发送结果 + 通道层重试次数（不含首次发送）。 */
    private record RetryOutcome(SendResult result, int retryCount) {
    }
}
