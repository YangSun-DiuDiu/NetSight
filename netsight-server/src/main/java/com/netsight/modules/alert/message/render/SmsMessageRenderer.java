package com.netsight.modules.alert.message.render;

import cn.hutool.core.util.StrUtil;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageVars;
import com.netsight.modules.alert.message.SmsTemplateRegistry;
import com.netsight.modules.alert.message.SmsTemplateRegistry.Entry;
import com.netsight.modules.alert.message.SmsTemplateRegistry.SmsVar;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 短信渲染器（阿里云 / 腾讯云共用一套逻辑）。
 * <p>模板号与占位符有序列表来自平台固定注册表 {@link SmsTemplateRegistry}；签名来自租户通道实例配置。
 * 上下文是跨模块超集：只组装当前模板条目声明的占位符，超集中其余键不进下发参数；缺失键取值空串，不存 null。
 * <ul>
 *     <li>必填变量为空 → 阻断并报缺失变量；可选变量为空 → 不放入 paramMap；</li>
 *     <li>注册表条目未登记的场景，占位符回落存量通道配置 {@code templateVarNames}（仅过渡兼容）；</li>
 *     <li>模板号优先注册表固定值，为空时回落通道实例配置（存量兼容，稳定后清理）。</li>
 * </ul>
 */
@Component
public class SmsMessageRenderer implements MessageRenderer {

    @Override
    public String channelType() {
        return "sms";
    }

    @Override
    public RenderedMessage render(MessageContext ctx, NotificationTemplate template, Map<String, Object> channelConfig) {
        Entry entry = SmsTemplateRegistry.resolve(ctx.getScene()).orElse(null);

        String templateCode = resolveTemplateCode(entry, channelConfig);
        if (StrUtil.isBlank(templateCode)) {
            throw new MessageRenderException("短信模板号未配置: 场景 " + ctx.getScene());
        }
        String signName = text(channelConfig == null ? null : channelConfig.get("signName"));
        if (StrUtil.isBlank(signName)) {
            throw new MessageRenderException("短信签名(signName)未配置");
        }

        List<SmsVar> vars = entry != null ? entry.vars() : legacyVars(channelConfig);
        Map<String, String> resolved = new LinkedHashMap<>();
        List<String> missingVars = new ArrayList<>();
        for (SmsVar var : vars) {
            String value = ctx.getVar(var.source());
            if (StrUtil.isBlank(value)) {
                if (var.required()) {
                    missingVars.add(var.source());
                }
                continue;
            }
            resolved.put(var.provider(), value);
        }
        if (!missingVars.isEmpty()) {
            throw new MessageRenderException("缺失变量: " + String.join(",", missingVars));
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateCode", templateCode);
        payload.put("signName", signName);
        payload.put("paramMap", resolved);

        return RenderedMessage.builder()
                .channelType(channelType())
                .title(ctx.getTitle())
                .content(SpecText.render(template.getContent(), ctx))
                .providerTemplateCode(templateCode)
                .payload(payload)
                .missingVars(missingVars)
                .build();
    }

    /** 模板号：注册表固定值优先；为空回落存量通道实例配置。 */
    private static String resolveTemplateCode(Entry entry, Map<String, Object> channelConfig) {
        if (entry != null && StrUtil.isNotBlank(entry.templateCode())) {
            return entry.templateCode();
        }
        return text(channelConfig == null ? null : channelConfig.get("templateCode"));
    }

    /** 未登记场景的过渡回落：按通道配置 templateVarNames（小驼峰逗号分隔）推导占位符，均按可选处理。 */
    private static List<SmsVar> legacyVars(Map<String, Object> channelConfig) {
        List<SmsVar> out = new ArrayList<>();
        String varNames = text(channelConfig == null ? null : channelConfig.get("templateVarNames"));
        if (StrUtil.isBlank(varNames)) {
            return out;
        }
        for (String name : varNames.split(",")) {
            String provider = name.trim();
            if (provider.isEmpty()) {
                continue;
            }
            out.add(new SmsVar(provider, MessageVars.camelToSnake(provider), false));
        }
        return out;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
