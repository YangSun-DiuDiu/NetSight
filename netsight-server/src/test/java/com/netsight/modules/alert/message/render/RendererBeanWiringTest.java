package com.netsight.modules.alert.message.render;

import com.netsight.modules.alert.message.MessageRendererRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 渲染器容器装配守卫：{@link MessageRendererRegistry} 通过构造注入 {@code List<MessageRenderer>} 收集渲染器，
 * 三个通道渲染器必须是 Spring Bean，否则容器启动时集合为空、运行期全部回落 LegacyRenderer（新链路等于没生效）。
 * <p>这里不启 Spring 上下文，只校验注解与族归一化规则，成本低但能挡住"忘记加 @Component"的回归。
 */
class RendererBeanWiringTest {

    @Test
    void channelRenderersMustBeSpringComponents() {
        assertTrue(SmsMessageRenderer.class.isAnnotationPresent(Component.class),
                "SmsMessageRenderer 必须注册为 Spring Bean");
        assertTrue(WechatMessageRenderer.class.isAnnotationPresent(Component.class),
                "WechatMessageRenderer 必须注册为 Spring Bean");
        assertTrue(PushplusMessageRenderer.class.isAnnotationPresent(Component.class),
                "PushplusMessageRenderer 必须注册为 Spring Bean");
    }

    @Test
    void legacyRendererMustNotBeComponent() {
        // LegacyRenderer 由注册中心内部 new，若同时注册为 Bean 会出现重复实例并参与集合注入
        assertFalse(LegacyRenderer.class.isAnnotationPresent(Component.class),
                "LegacyRenderer 不应注册为 Spring Bean");
    }

    @Test
    void familyNormalizationCoversMixedChannelTypeSpellings() {
        assertEquals("sms", MessageRendererRegistry.familyOf("sms"));
        assertEquals("sms", MessageRendererRegistry.familyOf("aliyun_sms"));
        assertEquals("sms", MessageRendererRegistry.familyOf("tencent_sms"));
        assertEquals("wechat", MessageRendererRegistry.familyOf("wechat"));
        assertEquals("wechat", MessageRendererRegistry.familyOf("wechat_mp"));
        assertEquals("pushplus", MessageRendererRegistry.familyOf("pushplus"));
        assertEquals("webhook", MessageRendererRegistry.familyOf("webhook"));
        assertEquals(null, MessageRendererRegistry.familyOf(null));
    }
}
