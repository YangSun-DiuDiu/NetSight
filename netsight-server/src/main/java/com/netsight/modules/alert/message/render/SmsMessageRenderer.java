package com.netsight.modules.alert.message.render;

import cn.hutool.core.util.StrUtil;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 短信渲染器（仅阿里云短信）。
 * <p>模板号与有序变量映射来自模板行 {@code render_spec_json}（{@link SmsTemplateSpec}）；
 * 签名来自租户通道实例配置。上下文是跨模块超集：只组装当前模板 spec 声明的占位符，
 * 超集中其余键不进下发参数；缺失键取值空串，不存 null。
 * <ul>
 *     <li>必填变量为空 → 阻断并报缺失变量；可选变量为空 → 不放入 paramMap；</li>
 *     <li>占位符清单只取自模板 spec，不再从通道配置推导变量名；</li>
 *     <li>模板号只取自模板 spec，通道配置仅提供 signName 等账号/签名信息。</li>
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
        SmsTemplateSpec spec = SmsTemplateSpec.from(template.getRenderSpecJson());
        if (!spec.hasTemplateCode()) {
            throw new MessageRenderException("短信供应商模板号未配置，请在消息模板中完善 providerTemplateCode（业务类型: "
                    + ctx.getBizType() + "）");
        }

        String signName = text(channelConfig == null ? null : channelConfig.get("signName"));
        if (StrUtil.isBlank(signName)) {
            throw new MessageRenderException("短信签名(signName)未配置");
        }

        Map<String, String> resolved = new LinkedHashMap<>();
        List<String> missingVars = new ArrayList<>();
        for (SmsTemplateSpec.Var var : spec.vars()) {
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
        payload.put("templateCode", spec.providerTemplateCode());
        payload.put("signName", signName);
        payload.put("paramMap", resolved);

        return RenderedMessage.builder()
                .channelType(channelType())
                .title(ctx.getTitle())
                .content(SpecText.render(template.getContent(), ctx))
                .providerTemplateCode(spec.providerTemplateCode())
                .payload(payload)
                .missingVars(missingVars)
                .build();
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
