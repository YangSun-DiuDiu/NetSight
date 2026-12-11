package com.netsight.modules.alert.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 接收人策略解析器单测：严格 JSON 与历史非标准格式（键名无引号）都必须正确提取 contactIds。
 */
class NotificationStrategyParserTest {

    @Test
    void parsesCanonicalStrictJson() {
        assertEquals(List.of(1L),
                NotificationStrategyParser.parseContactIds("{\"type\":\"fixed\",\"contactIds\":[1]}"));
        assertEquals(List.of(15L, 16L, 17L),
                NotificationStrategyParser.parseContactIds("{\"type\":\"fixed\",\"contactIds\":[15,16,17]}"));
    }

    @Test
    void parsesLegacyUnquotedKeys() {
        // 115 现网 rid1/rid7 的真实历史格式：{type: fixed, contactIds: [1]}
        assertEquals(List.of(1L),
                NotificationStrategyParser.parseContactIds("{type: fixed, contactIds: [1]}"));
        assertEquals(List.of(2L, 3L),
                NotificationStrategyParser.parseContactIds("{type: fixed, contactIds: [2, 3]}"));
    }

    @Test
    void parsesQuotedNumericElements() {
        assertEquals(List.of(1L, 2L),
                NotificationStrategyParser.parseContactIds("{\"contactIds\":[\"1\",\"2\"]}"));
    }

    @Test
    void toleratesBlankAndMissingKey() {
        assertTrue(NotificationStrategyParser.parseContactIds(null).isEmpty());
        assertTrue(NotificationStrategyParser.parseContactIds("").isEmpty());
        assertTrue(NotificationStrategyParser.parseContactIds("   ").isEmpty());
        assertTrue(NotificationStrategyParser.parseContactIds("{\"type\":\"fixed\"}").isEmpty());
        assertTrue(NotificationStrategyParser.parseContactIds("{type: fixed}").isEmpty());
        assertTrue(NotificationStrategyParser.parseContactIds("{\"contactIds\":[]}").isEmpty());
        assertTrue(NotificationStrategyParser.parseContactIds("not-a-strategy").isEmpty());
    }

    @Test
    void ignoresNonNumericTokens() {
        assertEquals(List.of(1L, 3L),
                NotificationStrategyParser.parseContactIds("{contactIds:[1,abc,3]}"));
    }
}
