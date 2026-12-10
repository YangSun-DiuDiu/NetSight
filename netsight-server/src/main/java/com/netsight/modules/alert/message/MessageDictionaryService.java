package com.netsight.modules.alert.message;

import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.render.MessageRenderer;
import com.netsight.modules.alert.message.render.RenderedMessage;
import com.netsight.modules.alert.service.NotifyChannelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 消息模板预览服务。
 * <p>预览：模板解析 → 渲染器路由 → 渲染，覆盖成功 / 缺模板 / 待运营配置 / 渲染失败四种状态。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageDictionaryService {

    private final MessageTemplateResolver templateResolver;
    private final MessageRendererRegistry rendererRegistry;
    private final NotifyChannelService notifyChannelService;
    private final ObjectMapper objectMapper;

    /**
     * 模板预览。响应字段：found / message / title / content / payload / payloadJson /
     * missingVars / providerTemplateCode / templateId / needsConfig / specVersion。
     */
    public Map<String, Object> preview(MessagePreviewRequest request) {
        Map<String, Object> resp = new LinkedHashMap<>();
        Long tenantId = SecurityUtils.getTenantId();
        if (tenantId == null || tenantId <= 0) {
            tenantId = 1L;
        }
        String bizType = request.getBizType() == null ? "" : request.getBizType();
        String channelType = request.getChannelType() == null ? "" : request.getChannelType();

        NotificationTemplate template = templateResolver.resolve(
                tenantId, bizType, channelType, request.getChannelId());
        if (template == null) {
            return fail(resp, false, "缺模板: " + bizType + "/" + channelType, null, 0);
        }
        if (template.getNeedsConfig() != null && template.getNeedsConfig() == 1) {
            return fail(resp, false, "模板待运营配置: " + bizType, template, 1);
        }

        MessageContext.Builder ctxBuilder = MessageContext.builder(bizType, tenantId, bizType);
        if (request.getVars() != null) {
            request.getVars().forEach((k, v) -> ctxBuilder.put(k, v == null ? "" : String.valueOf(v)));
        }
        MessageContext ctx = ctxBuilder.build();
        // 预览同源加载绑定通道实例的解密配置（签名/凭据），与派发链路一致传给渲染器
        Map<String, Object> channelConfig = resolveChannelConfig(request.getChannelId(), tenantId);
        MessageRenderer renderer = rendererRegistry.resolve(template);
        RenderedMessage rendered;
        try {
            rendered = renderer.render(ctx, template, channelConfig);
        } catch (Exception e) {
            log.warn("模板预览渲染失败 bizType={} channel={}: {}", bizType, channelType, e.getMessage());
            return fail(resp, false, "渲染失败: " + e.getMessage(), template, 0);
        }

        resp.put("found", true);
        resp.put("message", "");
        resp.put("title", rendered.getTitle() == null ? "" : rendered.getTitle());
        resp.put("content", rendered.getContent() == null ? "" : rendered.getContent());
        resp.put("payload", rendered.getPayload());
        resp.put("payloadJson", toJson(rendered.getPayload()));
        resp.put("missingVars", rendered.getMissingVars() == null ? List.of() : rendered.getMissingVars());
        resp.put("providerTemplateCode",
                rendered.getProviderTemplateCode() == null ? "" : rendered.getProviderTemplateCode());
        resp.put("templateId", rendered.getTemplateId() == null ? "" : rendered.getTemplateId());
        resp.put("needsConfig", 0);
        resp.put("specVersion", template.getSpecVersion() == null ? 1 : template.getSpecVersion());
        return resp;
    }

    /** 加载绑定通道实例的解密配置；无 channelId、实例不存在/禁用/跨租户时返回 null，预览按空配置渲染。 */
    @SuppressWarnings("unchecked")
    private Map<String, Object> resolveChannelConfig(Long channelId, Long tenantId) {
        if (channelId == null) {
            return null;
        }
        try {
            List<Map<String, Object>> channels = notifyChannelService.resolveChannels(List.of(channelId), tenantId);
            if (channels.isEmpty()) {
                return null;
            }
            Object cfg = channels.get(0).get("config");
            return cfg instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
        } catch (Exception e) {
            log.warn("预览加载通道配置失败 channelId={}: {}", channelId, e.getMessage());
            return null;
        }
    }

    /** 填充失败响应字段；模板可能为 null。 */
    private Map<String, Object> fail(Map<String, Object> resp, boolean found, String message,
                                     NotificationTemplate template, int needsConfig) {
        resp.put("found", found);
        resp.put("message", message);
        resp.put("title", "");
        resp.put("content", "");
        resp.put("payload", null);
        resp.put("payloadJson", "");
        resp.put("missingVars", List.of());
        resp.put("providerTemplateCode", "");
        resp.put("templateId", "");
        resp.put("needsConfig", needsConfig);
        resp.put("specVersion", template == null || template.getSpecVersion() == null
                ? 1 : template.getSpecVersion());
        return resp;
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return obj instanceof Map ? "{}" : "[]";
        }
    }
}
