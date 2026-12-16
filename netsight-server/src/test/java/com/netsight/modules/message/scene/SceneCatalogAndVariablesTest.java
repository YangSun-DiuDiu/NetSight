package com.netsight.modules.message.scene;

import com.netsight.modules.alert.message.MessageContext;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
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

    @Test
    void projectsOrderDispatchVariablesWithTenantName() {
        SceneCatalog catalog = loadCatalog();
        SceneDefinition scene = catalog.require("WORK_ORDER_DISPATCH");
        MessageContext ctx = MessageContext.builder("order_dispatch", 34L, "WO-1")
                .put("order_no", "WO202612131003292564")
                .put("tenant_name", "宁波前湾新区青少年宫")
                .put("device_name", "链路D验证设备")
                .put("fault_desc", "设备离线")
                .build();

        Map<String, Object> vars = new SceneVariables().project(ctx, scene);

        assertEquals(4, vars.size(), "工单派单契约 4 个变量，避免平台 400006");
        // 顺序必须与平台 variablesJson 的 order 1..4 一致（orderNo / deviceName / tenantName / faultDesc）
        assertEquals(List.of("orderNo", "deviceName", "tenantName", "faultDesc"), List.copyOf(vars.keySet()));
        assertEquals("WO202612131003292564", vars.get("orderNo"));
        assertEquals("链路D验证设备", vars.get("deviceName"));
        assertEquals("宁波前湾新区青少年宫", vars.get("tenantName"));
        assertEquals("设备离线", vars.get("faultDesc"));

        // 租户名/设备名缺失时分别兜底 "-"、"未知设备"，避免平台 400004 或本地拒发
        MessageContext ctxNoTenant = MessageContext.builder("order_dispatch", 34L, "WO-2")
                .put("order_no", "WO-2")
                .put("fault_desc", "F2")
                .build();
        Map<String, Object> vars2 = new SceneVariables().project(ctxNoTenant, scene);
        assertEquals("-", vars2.get("tenantName"));
        assertEquals("未知设备", vars2.get("deviceName"));
    }

    @Test
    void truncatesOrderDispatchVariablesToPlatformMaxLength() {
        SceneCatalog catalog = loadCatalog();
        SceneDefinition scene = catalog.require("WORK_ORDER_DISPATCH");
        MessageContext ctx = MessageContext.builder("order_dispatch", 34L, "WO-3")
                .put("order_no", "WO" + "1".repeat(40))
                .put("device_name", "核心交换机-" + "长".repeat(40))
                .put("tenant_name", "租" + "户".repeat(40))
                .put("fault_desc", "端口GE0/1链路中断且设备无法ping通，需现场排查电源与光模块".repeat(3))
                .build();

        Map<String, Object> vars = new SceneVariables().project(ctx, scene);

        // 平台 SMS_512846259 的 maxLength 依次为 32/32/32/50，但阿里云渠道实测 faultDesc 上限 35，本地按 35 截断
        assertEquals(32, ((String) vars.get("orderNo")).length());
        assertEquals(32, ((String) vars.get("deviceName")).length());
        assertEquals(32, ((String) vars.get("tenantName")).length());
        assertEquals(35, ((String) vars.get("faultDesc")).length());
    }
}
