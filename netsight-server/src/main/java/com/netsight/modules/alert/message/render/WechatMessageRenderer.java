package com.netsight.modules.alert.message.render;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 微信服务号模板消息渲染器：fields 按后台字段前缀截断，模板 ID/跳转链接由模板行声明。
 */
@Component
public class WechatMessageRenderer implements MessageRenderer {

    @Override
    public String channelType() {
        return "wechat";
    }

    @Override
    public RenderedMessage render(MessageContext ctx, NotificationTemplate template, Map<String, Object> channelConfig) {
        JSONObject spec = SpecText.parseObject(template.getRenderSpecJson());

        String templateId = spec.getStr("templateId");
        if (StrUtil.isBlank(templateId)) {
            throw new MessageRenderException("微信模板ID(templateId)未配置");
        }

        String urlTemplate = spec.getStr("urlTemplate");
        String url = StrUtil.isBlank(urlTemplate) ? "" : SpecText.render(urlTemplate, ctx);
        if (StrUtil.isBlank(url)) {
            url = ctx.getJumpUrl();
        }

        Map<String, Object> data = new LinkedHashMap<>();
        JSONArray fields = spec.getJSONArray("fields");
        if (fields != null) {
            for (int i = 0; i < fields.size(); i++) {
                JSONObject field = fields.getJSONObject(i);
                String key = field.getStr("key");
                String expr = field.getStr("value");
                String fallback = field.getStr("default", "");

                String var = SpecText.extractVar(expr);
                String value = var != null ? ctx.getVar(var) : SpecText.render(expr, ctx);
                if (StrUtil.isBlank(value)) {
                    value = fallback;
                }
                value = cut(value, limit(key));
                data.put(key, Map.of("value", value));
            }
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateId", templateId);
        payload.put("url", url);
        payload.put("data", data);

        return RenderedMessage.builder()
                .channelType(channelType())
                .title(ctx.getTitle())
                .content(SpecText.render(template.getContent(), ctx))
                .templateId(templateId)
                .payload(payload)
                .missingVars(List.of())
                .build();
    }

    private static int limit(String key) {
        if (key == null) {
            return 20;
        }
        if (key.startsWith("thing") || key.startsWith("const")
                || key.startsWith("first") || key.startsWith("remark")) {
            return 20;
        }
        if (key.startsWith("phrase") || key.startsWith("letter") || key.startsWith("symbol")) {
            return 5;
        }
        if (key.startsWith("character_string") || key.startsWith("number")) {
            return 32;
        }
        if (key.startsWith("amount") || key.startsWith("date")) {
            return 10;
        }
        if (key.startsWith("time")) {
            return 20;
        }
        return 20;
    }

    private static String cut(String s, int max) {
        if (StrUtil.isBlank(s)) {
            return "";
        }
        String t = s.trim();
        int cp = t.codePointCount(0, t.length());
        if (cp <= max) {
            return t;
        }
        return t.substring(0, t.offsetByCodePoints(0, max));
    }
}
