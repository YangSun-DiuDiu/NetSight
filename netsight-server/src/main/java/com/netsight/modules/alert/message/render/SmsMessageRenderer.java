package com.netsight.modules.alert.message.render;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 短信渲染器：按 paramMap（供应商变量名 → 规范变量名）取值；模板号与签名跟模板行走。
 */
@Component
public class SmsMessageRenderer implements MessageRenderer {

    @Override
    public String channelType() {
        return "sms";
    }

    @Override
    public RenderedMessage render(MessageContext ctx, NotificationTemplate template) {
        JSONObject spec = SpecText.parseObject(template.getRenderSpecJson());

        String templateCode = spec.getStr("providerTemplateCode");
        if (StrUtil.isBlank(templateCode)) {
            throw new MessageRenderException("短信模板号(providerTemplateCode)未配置");
        }

        JSONObject paramMap = spec.getJSONObject("paramMap");
        Map<String, String> resolved = new LinkedHashMap<>();
        List<String> missingVars = new ArrayList<>();
        if (paramMap != null) {
            for (String providerName : paramMap.keySet()) {
                String canonical = paramMap.getStr(providerName);
                String value = ctx.getVar(canonical);
                if (StrUtil.isBlank(value)) {
                    missingVars.add(canonical);
                }
                resolved.put(providerName, value);
            }
        }
        if (!missingVars.isEmpty()) {
            throw new MessageRenderException("缺失变量: " + String.join(",", missingVars));
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateCode", templateCode);
        String signName = spec.getStr("signName");
        if (StrUtil.isNotBlank(signName)) {
            payload.put("signName", signName);
        }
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
}
