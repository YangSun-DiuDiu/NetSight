package com.netsight.modules.message.scene;

import com.netsight.modules.alert.message.MessageContext;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 场景契约：YAML 能加载、变量严格按契约投影（多传不发、少必填本地失败）。
 */
class SceneCatalogAndVariablesTest {

    private SceneCatalog loadCatalog() {
        com.netsight.modules.message.config.MessagePlatformProperties props =
                new com.netsight.modules.message.config.MessagePlatformProperties();
        props.setSceneCatalog("classpath:message-platform-scene-catalog.yml");
        SceneCatalog catalog = new SceneCatalog(props, new DefaultResourceLoader(), JsonMapper.builder().build());
        catalog.load();
        return catalog;
    }

    @Test
    void catalogLoadsAllDeclaredScenes() {
        SceneCatalog catalog = loadCatalog();

        assertEquals(5, catalog.all().size());
        assertEquals("OPS_ALERT_TRIGGERED", catalog.require("OPS_ALERT_TRIGGERED").getCode());
        assertEquals("device_offline", catalog.require("OPS_ALERT_TRIGGERED").getBizType());
        assertEquals("MOBILE", catalog.require("AUTH_SMS_CODE").getReceiveType());
    }

    @Test
    void projectsOnlyDeclaredVariablesAndAppliesDefaults() {
        SceneCatalog catalog = loadCatalog();
        SceneDefinition scene = catalog.require("OPS_ALERT_TRIGGERED");
        MessageContext ctx = MessageContext.builder("device_offline", 7L, "DEV-1")
                .put("device_name", "核心交换机")
                .put("device_ip", "10.0.0.1")
                .put("time", "2026-12-13 10:00:00")
                .put("tenant_name", "")
                .build();

        Map<String, Object> vars = new SceneVariables().project(ctx, scene);

        assertEquals(5, vars.size(), "只允许契约声明的变量，避免平台 400006");
        assertEquals("核心交换机", vars.get("deviceName"));
        assertEquals("未登记位置", vars.get("location"));
        assertEquals("-", vars.get("tenantName"));
    }

    @Test
    void missingRequiredVariableFailsLocally() {
        SceneCatalog catalog = loadCatalog();
        SceneDefinition scene = catalog.require("TICKET_CREATED");
        MessageContext ctx = MessageContext.builder("inspection_notice", 7L, "TASK-1")
                .put("plan_name", "机房月度点检")
                .put("plan_date", "2026-12-13")
                .build();

        LocalSceneException e = assertThrows(LocalSceneException.class,
                () -> new SceneVariables().project(ctx, scene));

        assertEquals("LOCAL_VAR_MISSING", e.getCode());
        assertTrue(e.getMessage().contains("deviceCount"));
    }

    @Test
    void convertsIntVariable() {
        SceneCatalog catalog = loadCatalog();
        SceneDefinition scene = catalog.require("TICKET_CREATED");
        MessageContext ctx = MessageContext.builder("inspection_notice", 7L, "TASK-1")
                .put("plan_name", "机房月度点检")
                .put("plan_date", "2026-12-13")
                .put("device_count", "12")
                .build();

        Map<String, Object> vars = new SceneVariables().project(ctx, scene);

        assertEquals(12, vars.get("deviceCount"));
    }
}
