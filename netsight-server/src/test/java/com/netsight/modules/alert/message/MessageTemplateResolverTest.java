package com.netsight.modules.alert.message;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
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
        t.setTemplateCode("device_offline");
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
        when(mapper.selectOverrideByChannelId(eq(1L), eq("device_offline"), eq("wechat"), eq(7L))).thenReturn(override);
        when(mapper.selectBaseline("device_offline", "wechat")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "device_offline", "wechat", 7L);

        assertNotNull(merged);
        assertEquals("基线正文", merged.getContent());
        String spec = merged.getRenderSpecJson();
        assertEquals("TPL_WX_1", JSONUtil.parseObj(spec).getStr("templateId"));
        assertTrue(JSONUtil.parseObj(spec).getJSONArray("fields").size() == 1);
    }

    @Test
    void fallsBackToBaselineWhenOverrideMissing() {
        NotificationTemplate baseline = row(0L, "基线正文", "{}", 0);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("device_offline"), eq("wechat"), eq(7L))).thenReturn(null);
        when(mapper.selectBaseline("device_offline", "wechat")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "device_offline", "wechat", 7L);

        assertNotNull(merged);
        assertEquals("基线正文", merged.getContent());
    }

    @Test
    void returnsNullWhenNeitherOverrideNorBaseline() {
        when(mapper.selectOverrideByChannelId(eq(1L), eq("x"), eq("sms"), eq(9L))).thenReturn(null);
        when(mapper.selectBaseline("x", "sms")).thenReturn(null);

        assertNull(resolver.resolve(1L, "x", "sms", 9L));
    }

    @Test
    void needsConfigFlagFromOverrideIsPreserved() {
        NotificationTemplate override = row(1L, "覆盖正文", "{}", 1);
        NotificationTemplate baseline = row(0L, "基线正文", "{}", 0);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("order_dispatch"), eq("sms"), eq(4L))).thenReturn(override);
        when(mapper.selectBaseline("order_dispatch", "sms")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "order_dispatch", "sms", 4L);

        assertEquals(1, merged.getNeedsConfig());
    }

    @Test
    void mergeSpecVarsReplacesNonEmptyArrayAndKeepsBaselineWhenEmpty() {
        NotificationTemplate baseline = row(0L, "基线正文",
                "{\"providerTemplateCode\":\"SMS_BASE\",\"vars\":["
                        + "{\"provider\":\"baseVar\",\"source\":\"base_source\",\"required\":true}]}", 0);
        baseline.setChannelType("sms");
        when(mapper.selectBaseline(eq("device_offline"), eq("sms"))).thenReturn(baseline);

        NotificationTemplate overrideVars = row(1L, "覆盖正文",
                "{\"providerTemplateCode\":\"SMS_OVER\",\"vars\":["
                        + "{\"provider\":\"overVar\",\"source\":\"over_source\",\"required\":false}]}", 0);
        overrideVars.setChannelType("sms");
        when(mapper.selectOverrideByChannelId(eq(1L), eq("device_offline"), eq("sms"), eq(7L)))
                .thenReturn(overrideVars);

        NotificationTemplate mergedVars = resolver.resolve(1L, "device_offline", "sms", 7L);
        JSONObject specVars = JSONUtil.parseObj(mergedVars.getRenderSpecJson());
        assertEquals("SMS_OVER", specVars.getStr("providerTemplateCode"));
        JSONArray vars = specVars.getJSONArray("vars");
        assertEquals(1, vars.size());
        assertEquals("overVar", vars.getJSONObject(0).getStr("provider"));
        assertEquals("over_source", vars.getJSONObject(0).getStr("source"));

        NotificationTemplate overrideEmptyVars = row(1L, "覆盖正文",
                "{\"providerTemplateCode\":\"  \",\"vars\":[]}", 0);
        overrideEmptyVars.setChannelType("sms");
        when(mapper.selectOverrideByChannelId(eq(1L), eq("device_offline"), eq("sms"), eq(7L)))
                .thenReturn(overrideEmptyVars);

        NotificationTemplate mergedEmptyVars = resolver.resolve(1L, "device_offline", "sms", 7L);
        JSONObject specEmptyVars = JSONUtil.parseObj(mergedEmptyVars.getRenderSpecJson());
        assertEquals("SMS_BASE", specEmptyVars.getStr("providerTemplateCode"));
        JSONArray emptyVars = specEmptyVars.getJSONArray("vars");
        assertEquals(1, emptyVars.size());
        assertEquals("baseVar", emptyVars.getJSONObject(0).getStr("provider"));

        NotificationTemplate overrideMissingVars = row(1L, "覆盖正文",
                "{\"providerTemplateCode\":\"SMS_OVER3\"}", 0);
        overrideMissingVars.setChannelType("sms");
        when(mapper.selectOverrideByChannelId(eq(1L), eq("device_offline"), eq("sms"), eq(7L)))
                .thenReturn(overrideMissingVars);

        NotificationTemplate mergedMissingVars = resolver.resolve(1L, "device_offline", "sms", 7L);
        JSONObject specMissingVars = JSONUtil.parseObj(mergedMissingVars.getRenderSpecJson());
        assertEquals("SMS_OVER3", specMissingVars.getStr("providerTemplateCode"));
        JSONArray missingVars = specMissingVars.getJSONArray("vars");
        assertEquals(1, missingVars.size());
        assertEquals("baseVar", missingVars.getJSONObject(0).getStr("provider"));
    }
}
