package com.netsight.modules.alert.message;

import cn.hutool.json.JSONUtil;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessageTemplateResolverTest {

    @Mock
    private NotificationTemplateMapper mapper;

    private MessageTemplateResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new MessageTemplateResolver(mapper);
    }

    private NotificationTemplate row(Long tenantId, String content, String spec, Integer needsConfig) {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(tenantId);
        t.setTemplateCode("tpl_device_offline");
        t.setChannelType("wechat");
        t.setContent(content);
        t.setRenderSpecJson(spec);
        t.setNeedsConfig(needsConfig);
        return t;
    }

    @Test
    void overrideKeepsProviderIdAndBaselineFillsFieldsLayout() {
        NotificationTemplate override = row(1L, "", "{\"templateId\":\"TPL_WX_1\"}", 0);
        NotificationTemplate baseline = row(0L, "基线正文", "{\"fields\":[{\"key\":\"thing2\",\"value\":\"{{device_name}}\"}]}", 0);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("tpl_device_offline"), eq("wechat"), eq(7L))).thenReturn(override);
        when(mapper.selectBaseline("tpl_device_offline", "wechat")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "tpl_device_offline", "wechat", 7L);

        assertNotNull(merged);
        assertEquals("基线正文", merged.getContent());
        String spec = merged.getRenderSpecJson();
        assertEquals("TPL_WX_1", JSONUtil.parseObj(spec).getStr("templateId"));
        assertTrue(JSONUtil.parseObj(spec).getJSONArray("fields").size() == 1);
    }

    @Test
    void fallsBackToBaselineWhenOverrideMissing() {
        NotificationTemplate baseline = row(0L, "基线正文", "{}", 0);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("tpl_device_offline"), eq("wechat"), eq(7L))).thenReturn(null);
        when(mapper.selectBaseline("tpl_device_offline", "wechat")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "tpl_device_offline", "wechat", 7L);

        assertNotNull(merged);
        assertEquals("基线正文", merged.getContent());
    }

    @Test
    void returnsNullWhenNeitherOverrideNorBaseline() {
        when(mapper.selectOverrideByChannelId(eq(1L), eq("tpl_x"), eq("sms"), eq(9L))).thenReturn(null);
        when(mapper.selectBaseline("tpl_x", "sms")).thenReturn(null);

        assertNull(resolver.resolve(1L, "tpl_x", "sms", 9L));
    }

    @Test
    void needsConfigFlagFromOverrideIsPreserved() {
        NotificationTemplate override = row(1L, "覆盖正文", "{}", 1);
        NotificationTemplate baseline = row(0L, "基线正文", "{}", 0);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("tpl_order_dispatch"), eq("sms"), eq(4L))).thenReturn(override);
        when(mapper.selectBaseline("tpl_order_dispatch", "sms")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "tpl_order_dispatch", "sms", 4L);

        assertEquals(1, merged.getNeedsConfig());
    }
}
