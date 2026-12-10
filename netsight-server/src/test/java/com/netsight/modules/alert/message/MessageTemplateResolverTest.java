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

    private NotificationTemplate row(Long tenantId, String channelType, String content, String spec, Integer needsConfig) {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(tenantId);
        t.setTemplateCode("device_offline");
        t.setChannelType(channelType);
        t.setContent(content);
        t.setRenderSpecJson(spec);
        t.setNeedsConfig(needsConfig);
        return t;
    }

    @Test
    void overrideKeepsProviderIdAndBaselineFillsFieldsLayout() {
        NotificationTemplate override = row(1L, "wechat", "", "{\"templateId\":\"TPL_WX_1\"}", 0);
        NotificationTemplate baseline = row(0L, "wechat", "基线正文", "{\"fields\":[{\"key\":\"thing2\",\"value\":\"{{device_name}}\"}]}", 0);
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
        NotificationTemplate baseline = row(0L, "wechat", "基线正文", "{}", 0);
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

    // ---------- T6c：needs_config 由合并后最终契约判定（不再取或） ----------

    @Test
    void overrideOwnCodeClearsBaselineNeedsConfig() {
        // 基线按设计长期无号 needs=1；租户覆盖行填了自有模板号 → 合并后必须为 0，否则覆盖行永远发不出去
        NotificationTemplate baseline = row(0L, "sms", "基线正文", "{\"vars\":[]}", 1);
        NotificationTemplate override = row(1L, "sms", "覆盖正文",
                "{\"providerTemplateCode\":\"SMS_OVER\"}", 0);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("order_dispatch"), eq("sms"), eq(4L))).thenReturn(override);
        when(mapper.selectBaseline("order_dispatch", "sms")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "order_dispatch", "sms", 4L);

        assertEquals(0, merged.getNeedsConfig());
    }

    @Test
    void mergedSpecWithoutCodeKeepsNeedsConfigOne() {
        // 合并后仍无供应商模板号（sms 族）→ 1，与两行各自标志位无关
        NotificationTemplate baseline = row(0L, "sms", "基线正文", "{\"vars\":[]}", 1);
        NotificationTemplate override = row(1L, "sms", "覆盖正文", "{\"vars\":[]}", 0);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("device_offline"), eq("sms"), eq(7L))).thenReturn(override);
        when(mapper.selectBaseline("device_offline", "sms")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "device_offline", "sms", 7L);

        assertEquals(1, merged.getNeedsConfig());
    }

    @Test
    void nonSmsMergedNeedsConfigAlwaysZero() {
        // 非 sms 族不存在短信模板号概念，即便行上标志位为 1 也必须归零
        NotificationTemplate baseline = row(0L, "wechat", "基线正文", "{}", 1);
        NotificationTemplate override = row(1L, "wechat", "覆盖正文", "{}", 1);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("device_offline"), eq("wechat"), eq(7L))).thenReturn(override);
        when(mapper.selectBaseline("device_offline", "wechat")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "device_offline", "wechat", 7L);

        assertEquals(0, merged.getNeedsConfig());
    }

    @Test
    void overrideExplicitNeedsOneWithCodeIsCleared() {
        // 契约优先于标志位：override 显式 needs=1 但 spec 已有模板号 → 0
        NotificationTemplate baseline = row(0L, "sms", "基线正文", "{}", 0);
        NotificationTemplate override = row(1L, "sms", "覆盖正文",
                "{\"providerTemplateCode\":\"SMS_OVER\"}", 1);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("order_dispatch"), eq("sms"), eq(4L))).thenReturn(override);
        when(mapper.selectBaseline("order_dispatch", "sms")).thenReturn(baseline);

        NotificationTemplate merged = resolver.resolve(1L, "order_dispatch", "sms", 4L);

        assertEquals(0, merged.getNeedsConfig());
    }

    @Test
    void mergeSpecVarsReplacesNonEmptyArrayAndKeepsBaselineWhenEmpty() {
        NotificationTemplate baseline = row(0L, "sms", "基线正文",
                "{\"providerTemplateCode\":\"SMS_BASE\",\"vars\":["
                        + "{\"provider\":\"baseVar\",\"source\":\"base_source\",\"required\":true}]}", 0);
        when(mapper.selectBaseline(eq("device_offline"), eq("sms"))).thenReturn(baseline);

        NotificationTemplate overrideVars = row(1L, "sms", "覆盖正文",
                "{\"providerTemplateCode\":\"SMS_OVER\",\"vars\":["
                        + "{\"provider\":\"overVar\",\"source\":\"over_source\",\"required\":false}]}", 0);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("device_offline"), eq("sms"), eq(7L)))
                .thenReturn(overrideVars);

        NotificationTemplate mergedVars = resolver.resolve(1L, "device_offline", "sms", 7L);
        JSONObject specVars = JSONUtil.parseObj(mergedVars.getRenderSpecJson());
        assertEquals("SMS_OVER", specVars.getStr("providerTemplateCode"));
        JSONArray vars = specVars.getJSONArray("vars");
        assertEquals(1, vars.size());
        assertEquals("overVar", vars.getJSONObject(0).getStr("provider"));
        assertEquals("over_source", vars.getJSONObject(0).getStr("source"));

        NotificationTemplate overrideEmptyVars = row(1L, "sms", "覆盖正文",
                "{\"providerTemplateCode\":\"  \",\"vars\":[]}", 0);
        when(mapper.selectOverrideByChannelId(eq(1L), eq("device_offline"), eq("sms"), eq(7L)))
                .thenReturn(overrideEmptyVars);

        NotificationTemplate mergedEmptyVars = resolver.resolve(1L, "device_offline", "sms", 7L);
        JSONObject specEmptyVars = JSONUtil.parseObj(mergedEmptyVars.getRenderSpecJson());
        assertEquals("SMS_BASE", specEmptyVars.getStr("providerTemplateCode"));
        JSONArray emptyVars = specEmptyVars.getJSONArray("vars");
        assertEquals(1, emptyVars.size());
        assertEquals("baseVar", emptyVars.getJSONObject(0).getStr("provider"));

        NotificationTemplate overrideMissingVars = row(1L, "sms", "覆盖正文",
                "{\"providerTemplateCode\":\"SMS_OVER3\"}", 0);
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
