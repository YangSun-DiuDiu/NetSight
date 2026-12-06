package com.netsight.modules.alert.message.render;

import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 旧模板灰度兜底：spec_version=1 的模板不进入新渲染管线，正文仅做占位符备份渲染，
 * 通道私有参数与下发逻辑仍由既有发送器处理。
 */
public class LegacyRenderer implements MessageRenderer {

    @Override
    public String channelType() {
        return "legacy";
    }

    @Override
    public RenderedMessage render(MessageContext ctx, NotificationTemplate template, Map<String, Object> channelConfig) {
        String content = SpecText.render(template.getContent(), ctx);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("legacy", true);
        payload.put("contentVars", ctx.vars());

        return RenderedMessage.builder()
                .channelType("legacy")
                .title(ctx.getTitle())
                .content(content)
                .payload(payload)
                .missingVars(List.of())
                .build();
    }
}
