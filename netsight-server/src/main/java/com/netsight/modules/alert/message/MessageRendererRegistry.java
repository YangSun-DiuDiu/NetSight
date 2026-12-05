package com.netsight.modules.alert.message;

import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.render.LegacyRenderer;
import com.netsight.modules.alert.message.render.MessageRenderer;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 渲染器注册中心：按通道类型族路由；spec_version=1 或未知类型回退 {@link LegacyRenderer}。
 * <p>类型族归一化：模板行 channel_type 存在族类型（sms/wechat/pushplus）与实例类型
 * （aliyun_sms/tencent_sms/wechat_mp）混存，注册中心先归一到族再取渲染器。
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
        return byType.getOrDefault(familyOf(channelType), legacyRenderer);
    }

    /** 旧模板（spec_version=1）强制走 Legacy，不进入新渲染管线。 */
    public MessageRenderer resolve(NotificationTemplate template) {
        if (template != null && template.getSpecVersion() != null && template.getSpecVersion() == 1) {
            return legacyRenderer;
        }
        return get(template == null ? null : template.getChannelType());
    }

    /**
     * 通道类型 → 渲染器族归一化：
     * sms 族：sms / aliyun_sms / tencent_sms；wechat 族：wechat / wechat_mp；pushplus 族：pushplus。
     * 未命中族时原样返回，由调用方回落 Legacy。
     * <p>同时对外暴露给派发核心判断「模板行族类型与通道实例类型是否同一族」，
     * 保证与渲染器路由使用同一套规则，避免两处口径漂移。
     */
    public static String familyOf(String channelType) {
        if (channelType == null || channelType.isEmpty()) {
            return null;
        }
        return switch (channelType) {
            case "sms", "aliyun_sms", "tencent_sms" -> "sms";
            case "wechat", "wechat_mp" -> "wechat";
            case "pushplus" -> "pushplus";
            default -> channelType;
        };
    }
}
