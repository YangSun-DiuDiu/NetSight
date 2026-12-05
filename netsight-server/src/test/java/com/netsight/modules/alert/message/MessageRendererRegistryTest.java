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

class MessageRendererRegistryTest {

    private final MessageRendererRegistry registry = new MessageRendererRegistry(
            List.of(new SmsMessageRenderer(), new WechatMessageRenderer(), new PushplusMessageRenderer()));

    @Test
    void resolvesRendererByChannelType() {
        assertInstanceOf(SmsMessageRenderer.class, registry.get("sms"));
        assertInstanceOf(WechatMessageRenderer.class, registry.get("wechat"));
        assertInstanceOf(PushplusMessageRenderer.class, registry.get("pushplus"));
    }

    @Test
    void unknownChannelTypeFallsBackToLegacy() {
        assertInstanceOf(LegacyRenderer.class, registry.get("webhook"));
    }

    @Test
    void specVersionOneAlwaysUsesLegacy() {
        NotificationTemplate tpl = new NotificationTemplate();
        tpl.setChannelType("sms");
        tpl.setSpecVersion(1);

        assertInstanceOf(LegacyRenderer.class, registry.resolve(tpl));
    }
}
