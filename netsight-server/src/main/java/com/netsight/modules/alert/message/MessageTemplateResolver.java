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

    public NotificationTemplate resolve(Long tenantId, String bizType, String channelType, Long channelId) {
        NotificationTemplate override = channelId != null
                ? templateMapper.selectOverrideByChannelId(tenantId, bizType, channelType, channelId)
                : templateMapper.selectOverrideDefault(tenantId, bizType, channelType);
        NotificationTemplate baseline = templateMapper.selectBaseline(bizType, channelType);

        if (override == null && baseline == null) {
            return null;
        }
        return merge(override, baseline);
    }

    /**
     * 业务派发链路专用：调用方已按业务类型取出模板行，直接透传该行做基线字段兜底合并，
     * 不再按通道实例类型二次查询。
     * <p>兼容背景：存量模板行 channel_type 写族类型（sms），通道实例写实例类型（aliyun_sms），
     * 若再拿实例类型回查模板，会遇到族类型行查不到而误落「缺模板」。
     *
     * @param override 业务链路已查到的模板行；为 null 返回 null
     */
    public NotificationTemplate mergeWithBaseline(NotificationTemplate override) {
        if (override == null) {
            return null;
        }
        NotificationTemplate baseline = templateMapper.selectBaseline(
                override.getTemplateCode(), override.getChannelType());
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
        merged.setNeedsConfig(needsConfigOf(merged.getChannelType(), merged.getRenderSpecJson()));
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
     * needs_config 由合并后的最终契约判定：仅 sms 族存在“供应商模板号”概念——最终 spec 无号=1、有号=0；
     * 非 sms 族恒 0。不再对两行标志位取“或”，避免基线期的暂缺标记压死已填自有模板号的租户覆盖行。
     */
    private static int needsConfigOf(String channelType, String renderSpecJson) {
        if (!"sms".equals(MessageRendererRegistry.familyOf(channelType))) {
            return 0;
        }
        JSONObject spec = SpecText.parseObject(renderSpecJson);
        return StrUtil.isNotBlank(spec.getStr("providerTemplateCode")) ? 0 : 1;
    }

    /**
     * 合并 render_spec_json：标量覆盖行非空优先；paramMap/fields/vars 覆盖行非空才替换基线布局。
     */
    private String mergeSpec(JSONObject base, JSONObject override) {
        JSONObject merged = base != null ? new JSONObject(base) : new JSONObject();
        if (override != null) {
            override.forEach((key, value) -> {
                if ("paramMap".equals(key) || "fields".equals(key) || "vars".equals(key)) {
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
