package com.netsight.modules.alert.message.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmsTemplateSpecTest {

    @Test
    void parsesCodeAndOrderedVars() {
        String json = "{\"providerTemplateCode\":\"SMS_512061244\",\"vars\":["
                + "{\"provider\":\"deviceName\",\"source\":\"device_name\",\"required\":true},"
                + "{\"provider\":\"deviceIp\",\"source\":\"device_ip\",\"required\":false},"
                + "{\"provider\":\"time\",\"source\":\"time\"}]}";

        SmsTemplateSpec spec = SmsTemplateSpec.from(json);

        assertEquals("SMS_512061244", spec.providerTemplateCode());
        assertEquals(3, spec.vars().size());
        assertEquals(new SmsTemplateSpec.Var("deviceName", "device_name", true), spec.vars().get(0));
        assertEquals(new SmsTemplateSpec.Var("deviceIp", "device_ip", false), spec.vars().get(1));
        assertEquals(new SmsTemplateSpec.Var("time", "time", true), spec.vars().get(2));
    }

    @Test
    void blankOrInvalidJsonReturnsEmpty() {
        for (String json : new String[]{null, "", "not-json"}) {
            SmsTemplateSpec spec = SmsTemplateSpec.from(json);
            assertEquals(SmsTemplateSpec.empty(), spec);
            assertFalse(spec.hasTemplateCode());
            assertTrue(spec.vars().isEmpty());
        }
    }

    @Test
    void missingRequiredDefaultsTrue() {
        String json = "{\"vars\":["
                + "{\"provider\":\"a\",\"source\":\"a_source\"},"
                + "{\"provider\":\"b\",\"source\":\"b_source\",\"required\":false}]}";

        SmsTemplateSpec spec = SmsTemplateSpec.from(json);

        assertTrue(spec.vars().get(0).required());
        assertFalse(spec.vars().get(1).required());
    }

    @Test
    void blankProviderOrSourceSkipped() {
        String json = "{\"vars\":["
                + "{\"provider\":\"ok\",\"source\":\"ok_source\"},"
                + "{\"provider\":\"  \",\"source\":\"blank_provider\"},"
                + "{\"provider\":\"blank_source\",\"source\":\"  \"},"
                + "{\"provider\":\"\",\"source\":\"\"}]}";

        SmsTemplateSpec spec = SmsTemplateSpec.from(json);

        assertEquals(1, spec.vars().size());
        assertEquals(new SmsTemplateSpec.Var("ok", "ok_source", true), spec.vars().get(0));
    }

    @Test
    void blankCodeNormalizedToNull() {
        SmsTemplateSpec spec = SmsTemplateSpec.from("{\"providerTemplateCode\":\"   \"}");

        assertEquals(null, spec.providerTemplateCode());
        assertFalse(spec.hasTemplateCode());
    }
}
