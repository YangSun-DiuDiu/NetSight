package com.netsight.modules.alert.message;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.alert.entity.MessageScene;
import com.netsight.modules.alert.entity.MessageVariable;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.MessageSceneMapper;
import com.netsight.modules.alert.mapper.MessageVariableMapper;
import com.netsight.modules.alert.message.render.MessageRenderer;
import com.netsight.modules.alert.message.render.RenderedMessage;
import com.netsight.modules.alert.service.NotifyChannelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 消息场景 / 变量字典与模板预览服务。
 * <ul>
 *     <li>场景字典：message_scene 启用行；</li>
 *     <li>变量字典合并顺序：'*' 公共 → 场景 var_group 变量组 → 场景编码本身，按 varName 去重保序、sortNo 升序；</li>
 *     <li>预览：模板解析 → 渲染器路由 → 渲染，覆盖成功 / 缺模板 / 待运营配置 / 渲染失败四种状态。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageDictionaryService {

    private final MessageSceneMapper sceneMapper;
    private final MessageVariableMapper variableMapper;
    private final MessageTemplateResolver templateResolver;
    private final MessageRendererRegistry rendererRegistry;
    private final NotifyChannelService notifyChannelService;
    private final ObjectMapper objectMapper;

    /** 启用场景列表（按场景编码升序）。 */
    public List<MessageScene> listScenes() {
        return sceneMapper.selectList(new LambdaQueryWrapper<MessageScene>()
                .eq(MessageScene::getEnabled, 1)
                .orderByAsc(MessageScene::getSceneCode));
    }

    /**
     * 变量字典合并：公共 '*' → 场景变量组 → 场景编码本身；同名变量保留先出现者，组内按 sortNo 升序。
     */
    public List<MessageVariable> listVariables(String sceneCode) {
        List<MessageVariable> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        collect(variableMapper.selectList(publicVariablesWrapper()), out, seen);
        if (StringUtils.hasText(sceneCode)) {
            MessageScene scene = sceneMapper.selectById(sceneCode);
            if (scene != null && StringUtils.hasText(scene.getVarGroup())) {
                collect(variableMapper.selectList(variablesWrapper(scene.getVarGroup())), out, seen);
            }
            collect(variableMapper.selectList(variablesWrapper(sceneCode)), out, seen);
        }
        return out;
    }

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
        String sceneCode = request.getSceneCode() == null ? "" : request.getSceneCode();
        String channelType = request.getChannelType() == null ? "" : request.getChannelType();

        NotificationTemplate template = templateResolver.resolve(
                tenantId, sceneCode, channelType, request.getChannelId());
        if (template == null) {
            return fail(resp, false, "缺模板: " + sceneCode + "/" + channelType, null, 0);
        }
        if (template.getNeedsConfig() != null && template.getNeedsConfig() == 1) {
            return fail(resp, false, "模板待运营配置: " + sceneCode, template, 1);
        }

        MessageContext.Builder ctxBuilder = MessageContext.builder(sceneCode, tenantId, sceneCode);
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
            log.warn("模板预览渲染失败 scene={} channel={}: {}", sceneCode, channelType, e.getMessage());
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

    private void collect(List<MessageVariable> vars, List<MessageVariable> out, Set<String> seen) {
        if (vars == null) {
            return;
        }
        vars.stream()
                .sorted(Comparator.comparingInt(
                        v -> v.getSortNo() == null ? Integer.MAX_VALUE : v.getSortNo()))
                .forEach(v -> {
                    if (v.getVarName() != null && seen.add(v.getVarName())) {
                        out.add(v);
                    }
                });
    }

    private LambdaQueryWrapper<MessageVariable> publicVariablesWrapper() {
        return variablesWrapper("*");
    }

    private LambdaQueryWrapper<MessageVariable> variablesWrapper(String sceneCode) {
        return new LambdaQueryWrapper<MessageVariable>()
                .eq(MessageVariable::getSceneCode, sceneCode)
                .orderByAsc(MessageVariable::getSortNo);
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return obj instanceof Map ? "{}" : "[]";
        }
    }
}
