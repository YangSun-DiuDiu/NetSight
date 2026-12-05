package com.netsight.modules.alert.message;

import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.render.LegacyRenderer;
import com.netsight.modules.alert.message.render.MessageRenderer;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 渲染器注册中心：按通道类型路由；spec_version=1 或未知类型回退 {@link LegacyRenderer}。
 */
@Component
public class MessageRendererRegistry {

    private final Map<String, MessageRenderer> byType;
    private final LegacyRenderer legacyRenderer = new LegacyRenderer();

    public MessageRendererRegistry(List<MessageRenderer> renderers) {
        Map<String, MessageRenderer> map = new HashMap<>();
        renderers.forEach(renderer -> map.put(renderer.channelType(), renderer));
        this.byType = map;
    }

    public MessageRenderer get(String channelType) {
        return byType.getOrDefault(channelType, legacyRenderer);
    }

    /** 旧模板（spec_version=1）强制走 Legacy，不进入新渲染管线。 */
    public MessageRenderer resolve(NotificationTemplate template) {
        if (template != null && template.getSpecVersion() != null && template.getSpecVersion() == 1) {
            return legacyRenderer;
        }
        return get(template == null ? null : template.getChannelType());
    }
}
