package com.netsight.modules.alert.message.render;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PushPlus 渲染器：正文取模板 content，标题由 titleTemplate 模板化，解决标题恒为默认告警名的问题。
 */
@Component
public class PushplusMessageRenderer implements MessageRenderer {

    @Override
    public String channelType() {
        return "pushplus";
    }

    @Override
    public RenderedMessage render(MessageContext ctx, NotificationTemplate template, Map<String, Object> channelConfig) {
        JSONObject spec = SpecText.parseObject(template.getRenderSpecJson());

        String titleTemplate = StrUtil.blankToDefault(spec.getStr("titleTemplate"), "{{scene_title}}");
        String title = SpecText.render(titleTemplate, ctx);
        if (StrUtil.isBlank(title)) {
            title = ctx.getTitle();
        }

        String content = SpecText.render(template.getContent(), ctx);
        String format = StrUtil.blankToDefault(spec.getStr("format"), "html");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("content", content);
        payload.put("format", format);

        return RenderedMessage.builder()
                .channelType(channelType())
                .title(title)
                .content(content)
                .payload(payload)
                .missingVars(List.of())
                .build();
    }
}
