package com.netsight.modules.alert.message;

import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.render.LegacyRenderer;
import com.netsight.modules.alert.message.render.MessageRenderer;
import com.netsight.modules.alert.message.render.PushplusMessageRenderer;
import com.netsight.modules.alert.message.render.SmsMessageRenderer;
import com.netsight.modules.alert.message.render.WechatMessageRenderer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * 渲染器注册中心类型族归一化测试。
 * <p>模板行 channel_type 存在族类型（sms / wechat / pushplus）与实例类型
 * （aliyun_sms / wechat_mp / tencent_sms）混存：注册中心必须按归一化后的族取渲染器，
 * 实例类型命中同族渲染器；spec_version=1 仍强制 Legacy；未知族回落 Legacy。
 */
class MessageRendererRegistryTest {

    private MessageRendererRegistry registry() {
        List<MessageRenderer> renderers = List.of(
                new SmsMessageRenderer(),
                new WechatMessageRenderer(),
                new PushplusMessageRenderer());
        return new MessageRendererRegistry(renderers);
    }

    private NotificationTemplate template(String channelType, Integer specVersion) {
        NotificationTemplate t = new NotificationTemplate();
        t.setChannelType(channelType);
        t.setSpecVersion(specVersion);
        return t;
    }

    // ---------- 既有断言：直接按通道类型取渲染器 ----------

    @Test
    void resolvesRendererByChannelType() {
        assertInstanceOf(SmsMessageRenderer.class, registry().get("sms"));
        assertInstanceOf(WechatMessageRenderer.class, registry().get("wechat"));
        assertInstanceOf(PushplusMessageRenderer.class, registry().get("pushplus"));
    }

    @Test
    void unknownChannelTypeFallsBackToLegacy() {
        assertInstanceOf(LegacyRenderer.class, registry().get("webhook"));
    }

    @Test
    void specVersionOneAlwaysUsesLegacy() {
        assertInstanceOf(LegacyRenderer.class, registry().resolve(template("sms", 1)));
    }

    // ---------- A2 新增：实例类型族归一化 ----------

    @Test
    void aliyunSmsInstanceTypeFallsInSmsFamilyForSpecTwo() {
        MessageRenderer renderer = registry().resolve(template("aliyun_sms", 2));
        assertInstanceOf(SmsMessageRenderer.class, renderer);
    }

    @Test
    void tencentSmsInstanceTypeFallsInSmsFamilyForSpecTwo() {
        MessageRenderer renderer = registry().resolve(template("tencent_sms", 2));
        assertInstanceOf(SmsMessageRenderer.class, renderer);
    }

    @Test
    void smsFamilyTypeResolvesSmsRenderer() {
        assertInstanceOf(SmsMessageRenderer.class, registry().resolve(template("sms", 2)));
    }

    @Test
    void wechatMpInstanceTypeFallsInWechatFamily() {
        assertInstanceOf(WechatMessageRenderer.class, registry().resolve(template("wechat_mp", 2)));
    }

    @Test
    void wechatFamilyTypeResolvesWechatRenderer() {
        assertInstanceOf(WechatMessageRenderer.class, registry().resolve(template("wechat", 2)));
    }

    @Test
    void pushplusResolvesPushplusRenderer() {
        assertInstanceOf(PushplusMessageRenderer.class, registry().resolve(template("pushplus", 2)));
    }

    @Test
    void specVersionOneAlwaysLegacyEvenForInstanceType() {
        assertInstanceOf(LegacyRenderer.class, registry().resolve(template("aliyun_sms", 1)));
    }

    @Test
    void unknownFamilyFallsBackToLegacy() {
        assertInstanceOf(LegacyRenderer.class, registry().resolve(template("email", 2)));
    }
}
