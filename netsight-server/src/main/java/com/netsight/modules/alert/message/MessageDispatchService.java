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
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 消息派发核心：把 {@link MessageContext} → 模板解析 → 渲染 → 既有发送器 → 发送日志快照串成一条可复用链路。
 * <p>本服务纯增量编排，不接入任何旧业务入口；旧 {@code NotificationChannelService} 与既有发送器保持原样。
 * <ul>
 *     <li>模板缺失 / 待运营配置 / 渲染异常 / 通道未注册 四类失败均落失败日志，且不调用发送器；</li>
 *     <li>成功路径日志保留 sceneCode、payloadJson（渲染产物快照）、contextJson（变量上下文快照）；</li>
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
     * 按通道实例 ID 列表批量派发：解析通道实例 → 逐实例派发，同一「channelType#channelId」只发一次。
     *
     * @param ctx       统一消息上下文
     * @param contacts  通知联系人（不同通道按各自字段解析投递地址）
     * @param channelIds 渠道实例 ID 列表
     * @return 每个通道实例对应的发送日志
     */
    public List<NotificationLog> dispatch(MessageContext ctx, List<NotificationContact> contacts,
                                          List<Long> channelIds) {
        List<NotificationLog> logs = new ArrayList<>();
        if (ctx == null) {
            return logs;
        }
        List<NotificationContact> safeContacts = contacts == null ? List.of() : contacts;
        List<Map<String, Object>> channels = notifyChannelService.resolveChannels(channelIds, ctx.getTenantId());
        Set<String> doneKeys = new HashSet<>();
        for (Map<String, Object> ch : channels) {
            String channelType = String.valueOf(ch.get("channelType"));
            Long channelId = channelIdOf(ch);
            String channelKey = channelType + "#" + channelId;
            if (!doneKeys.add(channelKey)) {
                continue;
            }
            logs.add(dispatchOneChannel(ctx, safeContacts, ch, channelType, channelId));
        }
        return logs;
    }

    /**
     * 便捷单实例重载：单个联系人 + 单个通道实例；内部复用与 {@link #dispatch} 相同的单通道私有方法。
     *
     * @param ctx       统一消息上下文
     * @param contact   通知联系人（为空按空列表处理）
     * @param channelId 渠道实例 ID
     * @return 发送日志
     */
    public NotificationLog dispatchOne(MessageContext ctx, NotificationContact contact, Long channelId) {
        List<NotificationContact> contacts = contact == null ? List.of() : List.of(contact);
        List<Map<String, Object>> channels =
                notifyChannelService.resolveChannels(List.of(channelId), ctx.getTenantId());
        if (channels == null || channels.isEmpty()) {
            NotificationLog fail = baseLog(ctx, null, channelId);
            fail.setSuccess(0);
            fail.setErrorMsg("通道实例不存在或已禁用: " + channelId);
            fail.setContextJson(toJson(ctx.getVars()));
            logMapper.insert(fail);
            return fail;
        }
        Map<String, Object> ch = channels.get(0);
        String channelType = String.valueOf(ch.get("channelType"));
        Long resolvedChannelId = channelIdOf(ch);
        return dispatchOneChannel(ctx, contacts, ch, channelType, resolvedChannelId);
    }

    /**
     * 按场景派发：取该租户全部已绑定通道实例的启用模板行，去重后逐实例复用既有单通道链路。
     * <p>与旧「模板即通道」组派发的差异：模板行由场景编码（template_code）直接列出，通道实例从模板行的
     * channel_id 解析；模板族类型与实例类型不一致时落失败日志，不猜路由。
     *
     * @param ctx      统一消息上下文
     * @param contacts 通知联系人（不同通道按各自字段解析投递地址）
     * @return 每个通道实例对应的发送日志；无任何可用模板行时返回 1 条 success=0 失败日志
     */
    public List<NotificationLog> dispatchByScene(MessageContext ctx, List<NotificationContact> contacts) {
        if (ctx == null) {
            return new ArrayList<>();
        }
        List<NotificationContact> safeContacts = contacts == null ? List.of() : contacts;
        List<NotificationLog> logs = new ArrayList<>();
        List<NotificationTemplate> templates =
                templateMapper.selectBySceneBoundChannels(ctx.getTenantId(), ctx.getScene());
        if (templates == null || templates.isEmpty()) {
            logs.add(missingTemplateLog(ctx));
            return logs;
        }
        Set<String> doneKeys = new HashSet<>();
        for (NotificationTemplate tpl : templates) {
            Long channelId = tpl.getChannelId();
            if (channelId == null) {
                continue;
            }
            String family = tpl.getChannelType();
            if (!doneKeys.add(family + "#" + channelId)) {
                continue;
            }
            Map<String, Object> ch = resolveBoundChannel(ctx, family, channelId, logs);
            if (ch == null) {
                continue;
            }
            String instanceType = String.valueOf(ch.get("channelType"));
            if (!familyMatches(family, instanceType)) {
                logs.add(failLog(ctx, instanceType, channelId,
                        "模板通道类型[" + family + "]与通道实例类型[" + instanceType + "]不一致，拒绝派发"));
                continue;
            }
            // 模板行直接透传：仅基线兜底合并，不再按实例类型二次查询（兼容 sms/aliyun_sms 混存）
            NotificationTemplate merged = templateResolver.mergeWithBaseline(tpl);
            logs.add(dispatchOneChannelWithTemplate(ctx, safeContacts, ch, instanceType, channelId, null, merged));
        }
        return logs;
    }

    /**
     * 直接派发（供登录验证码等场景）：模板解析与 {@link #dispatchByScene} 相同，
     * 接收人由入参显式给出，不查联系人、不做跨通道地址解析。
     *
     * @param ctx       统一消息上下文
     * @param receivers 显式接收人列表（手机号 / OpenID 等）
     * @return 发送日志；无任何可用模板行时返回 1 条 success=0 失败日志
     */
    public List<NotificationLog> dispatchDirect(MessageContext ctx, List<String> receivers) {
        if (ctx == null) {
            return new ArrayList<>();
        }
        List<String> safeReceivers = receivers == null ? List.of() : receivers;
        List<NotificationLog> logs = new ArrayList<>();
        List<NotificationTemplate> templates =
                templateMapper.selectBySceneBoundChannels(ctx.getTenantId(), ctx.getScene());
        if (templates == null || templates.isEmpty()) {
            logs.add(missingTemplateLog(ctx));
            return logs;
        }
        Set<String> doneKeys = new HashSet<>();
        for (NotificationTemplate tpl : templates) {
            Long channelId = tpl.getChannelId();
            if (channelId == null) {
                continue;
            }
            String family = tpl.getChannelType();
            if (!doneKeys.add(family + "#" + channelId)) {
                continue;
            }
            Map<String, Object> ch = resolveBoundChannel(ctx, family, channelId, logs);
            if (ch == null) {
                continue;
            }
            String instanceType = String.valueOf(ch.get("channelType"));
            if (!familyMatches(family, instanceType)) {
                logs.add(failLog(ctx, instanceType, channelId,
                        "模板通道类型[" + family + "]与通道实例类型[" + instanceType + "]不一致，拒绝派发"));
                continue;
            }
            NotificationTemplate merged = templateResolver.mergeWithBaseline(tpl);
            logs.add(dispatchOneChannelWithTemplate(ctx, List.of(), ch, instanceType, channelId, safeReceivers, merged));
        }
        return logs;
    }

    /**
     * 单通道编排链路：解析模板 → 渲染 → 取发送器 → 组装请求 → 发送重试 → 写日志快照。
     */
    private NotificationLog dispatchOneChannel(MessageContext ctx, List<NotificationContact> contacts,
                                               Map<String, Object> ch, String channelType, Long channelId) {
        return dispatchOneChannel(ctx, contacts, ch, channelType, channelId, null);
    }

    /**
     * 单通道编排链路（接收人可覆盖）。
     *
     * @param receiverOverride 显式接收人列表；为 null 时维持现有 contactService 按通道解析行为
     */
    private NotificationLog dispatchOneChannel(MessageContext ctx, List<NotificationContact> contacts,
                                               Map<String, Object> ch, String channelType, Long channelId,
                                               List<String> receiverOverride) {
        NotificationTemplate template = templateResolver.resolve(
                ctx.getTenantId(), ctx.getScene(), channelType, channelId);
        return dispatchOneChannelWithTemplate(ctx, contacts, ch, channelType, channelId, receiverOverride, template);
    }

    /**
     * 单通道编排链路（模板行已由调用方解析好并透传）。
     * <p>场景/直派链路不再按实例类型二次查询模板，避免族类型（sms）与实例类型（aliyun_sms）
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
            fail.setErrorMsg("缺模板: " + ctx.getScene() + "/" + channelType);
            fail.setContextJson(toJson(ctx.getVars()));
            logMapper.insert(fail);
            return fail;
        }
        // 模板待运营配置：禁止发送，落日志后跳过
        if (template.getNeedsConfig() != null && template.getNeedsConfig() == 1) {
            NotificationLog fail = baseLog(ctx, channelType, channelId);
            fail.setSuccess(0);
            fail.setErrorMsg("模板待运营配置: " + ctx.getScene());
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
        logEntry.setSceneCode(ctx.getScene());
        logEntry.setChannelType(channelType);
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

    /** 缺模板失败日志：场景/通道未绑定，不调用任何 Sender。 */
    private NotificationLog missingTemplateLog(MessageContext ctx) {
        NotificationLog fail = baseLog(ctx, null, null);
        fail.setSuccess(0);
        fail.setErrorMsg("缺模板: " + ctx.getScene() + "/通道未绑定");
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

    private Long channelIdOf(Map<String, Object> ch) {
        if (ch == null || ch.get("channelId") == null) {
            return null;
        }
        return ((Number) ch.get("channelId")).longValue();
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
