package com.netsight.modules.alert.message;

import com.netsight.modules.system.entity.SysTenant;
import com.netsight.modules.system.mapper.SysTenantMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessageContextFactoryTest {

    @Mock
    private SysTenantMapper tenantMapper;

    private MessageContextFactory factory;

    @BeforeEach
    void setUp() {
        factory = new MessageContextFactory(tenantMapper);
    }

    @Test
    void enrichesCommonVarsAndPreservesProvidedOnes() {
        SysTenant tenant = new SysTenant();
        tenant.setTenantName("思刊");
        when(tenantMapper.selectById(eq(1L))).thenReturn(tenant);

        MessageContext ctx = factory.create("tpl_device_offline", 1L, "DEV1",
                "设备告警", "critical", "/m/events/DEV1",
                Map.of("device_name", "核心交换机-1F"));

        assertEquals("思刊", ctx.getVar("tenant_name"));
        assertEquals("严重", ctx.getVar("severity_text"));
        assertEquals("critical", ctx.getVar("event_state"));
        assertEquals("核心交换机-1F", ctx.getVar("device_name"));
        assertNotNull(ctx.getVar("time"));
    }

    @Test
    void providedVarsOverrideEnrichment() {
        MessageContext ctx = factory.create("tpl_manual", 1L, "M1",
                "手动通知", "info", "",
                Map.of("tenant_name", "自定义租户", "severity_text", "自定义级别"));

        assertEquals("自定义租户", ctx.getVar("tenant_name"));
        assertEquals("自定义级别", ctx.getVar("severity_text"));
    }

    @Test
    void nullVarMapIsSafe() {
        MessageContext ctx = factory.create("tpl_auth_code", 1L, "PHONE",
                "登录验证码", "info", "", null);

        assertEquals("", ctx.getVar("device_name"));
        assertNotNull(ctx.getVar("time"));
    }
}
