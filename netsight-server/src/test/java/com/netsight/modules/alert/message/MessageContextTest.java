package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MessageContext 变量归一化：规范 snake_case 为准，camelCase 与历史别名只读兜底。
 */
class MessageContextTest {

    @Test
    void putNullValueBecomesEmptyString() {
        MessageContext ctx = MessageContext.builder("order_dispatch", 1L, "WO1")
                .put("order_no", "WO202612050001")
                .put("fault_desc", null)
                .build();

        assertEquals("order_dispatch", ctx.getBizType());
        assertEquals("", ctx.getVar("fault_desc"));
    }

    @Test
    void getVarReturnsExactSnakeName() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "DEV1")
                .put("device_name", "核心交换机-1F")
                .build();

        assertEquals("device_offline", ctx.getBizType());
        assertEquals("核心交换机-1F", ctx.getVar("device_name"));
    }

    @Test
    void getVarResolvesCamelCaseAlias() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "DEV1")
                .put("device_name", "核心交换机-1F")
                .put("device_ip", "192.168.1.1")
                .build();

        assertEquals("核心交换机-1F", ctx.getVar("deviceName"));
        assertEquals("192.168.1.1", ctx.getVar("deviceIp"));
    }

    @Test
    void getVarResolvesHistoryAlias() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "DEV1")
                .put("location", "一楼弱电间")
                .build();

        assertEquals("一楼弱电间", ctx.getVar("device_location"));
    }

    @Test
    void unknownVarReturnsEmptyString() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "M1")
                .put("content", "今晚割接")
                .build();

        assertEquals("", ctx.getVar("not_exist_var"));
    }

    @Test
    void varsMapIsImmutableCopy() {
        MessageContext ctx = MessageContext.builder("device_offline", 1L, "M1")
                .put("content", "今晚割接")
                .build();

        Map<String, String> vars = ctx.vars();
        assertFalse(vars.containsKey("injected"));
        assertThrows(UnsupportedOperationException.class, () -> vars.put("injected", "x"));

        assertEquals("", ctx.getVar("injected"));
        assertTrue(ctx.vars().containsKey("content"));
    }
}
