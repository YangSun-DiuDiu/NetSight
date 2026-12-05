package com.netsight.modules.alert.message;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.render.SpecText;
import org.springframework.stereotype.Component;

/**
 * 模板解析：租户覆盖行优先，缺字段回落平台基线（tenant_id=0）；基线不直接发送，只作文案/布局兜底。
 */
@Component
public class MessageTemplateResolver {

    private final NotificationTemplateMapper templateMapper;

    public MessageTemplateResolver(NotificationTemplateMapper templateMapper) {
        this.templateMapper = templateMapper;
    }

    public NotificationTemplate resolve(Long tenantId, String sceneCode, String channelType, Long channelId) {
        NotificationTemplate override = channelId != null
                ? templateMapper.selectOverrideByChannelId(tenantId, sceneCode, channelType, channelId)
                : templateMapper.selectOverrideDefault(tenantId, sceneCode, channelType);
        NotificationTemplate baseline = templateMapper.selectBaseline(sceneCode, channelType);

        if (override == null && baseline == null) {
            return null;
        }
        return merge(override, baseline);
    }

    private NotificationTemplate merge(NotificationTemplate override, NotificationTemplate baseline) {
        NotificationTemplate source = override != null ? override : baseline;

        NotificationTemplate merged = new NotificationTemplate();
        merged.setTenantId(source.getTenantId());
        merged.setTemplateCode(source.getTemplateCode());
        merged.setChannelType(source.getChannelType());
        merged.setChannelId(override != null && override.getChannelId() != null
                ? override.getChannelId() : baseline != null ? baseline.getChannelId() : null);
        merged.setTemplateName(firstNonBlank(
                override == null ? null : override.getTemplateName(),
                baseline == null ? null : baseline.getTemplateName()));
        merged.setContent(firstNonBlank(
                override == null ? null : override.getContent(),
                baseline == null ? null : baseline.getContent()));
        merged.setTitleTemplate(firstNonBlank(
                override == null ? null : override.getTitleTemplate(),
                baseline == null ? null : baseline.getTitleTemplate()));
        merged.setRenderSpecJson(mergeSpec(
                baseline == null ? null : SpecText.parseObject(baseline.getRenderSpecJson()),
                override == null ? null : SpecText.parseObject(override.getRenderSpecJson())));
        merged.setSpecVersion(firstInt(
                override == null ? null : override.getSpecVersion(),
                baseline == null ? null : baseline.getSpecVersion(), 1));
        int overrideNeeds = override != null && override.getNeedsConfig() != null ? override.getNeedsConfig() : 0;
        int baselineNeeds = baseline != null && baseline.getNeedsConfig() != null ? baseline.getNeedsConfig() : 0;
        merged.setNeedsConfig(Math.max(overrideNeeds, baselineNeeds));
        merged.setEnabled(1);
        return merged;
    }

    private static String firstNonBlank(String override, String baseline) {
        return StrUtil.isNotBlank(override) ? override : baseline;
    }

    private static Integer firstInt(Integer override, Integer baseline, int fallback) {
        return override != null ? override : (baseline != null ? baseline : fallback);
    }

    /**
     * 合并 render_spec_json：标量覆盖行非空优先；paramMap/fields 覆盖行非空才替换基线布局。
     */
    private String mergeSpec(JSONObject base, JSONObject override) {
        JSONObject merged = base != null ? new JSONObject(base) : new JSONObject();
        if (override != null) {
            override.forEach((key, value) -> {
                if ("paramMap".equals(key) || "fields".equals(key)) {
                    if (!isEmptyCollection(value)) {
                        merged.put(key, value);
                    }
                } else if (value != null && !(value instanceof String s && s.isBlank())) {
                    merged.put(key, value);
                }
            });
        }
        return merged.isEmpty() ? null : merged.toString();
    }

    private static boolean isEmptyCollection(Object value) {
        if (value instanceof JSONObject obj) {
            return obj.isEmpty();
        }
        if (value instanceof JSONArray arr) {
            return arr.isEmpty();
        }
        return value == null;
    }
}
