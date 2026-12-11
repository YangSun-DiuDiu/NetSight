package com.netsight.modules.alert.service;

import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationRuleMapper;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationRuleServiceTest {

    @Mock
    private NotificationRuleMapper ruleMapper;

    @Mock
    private NotificationTemplateMapper templateMapper;

    private NotificationRuleService service;

    @BeforeEach
    void setUp() {
        service = new NotificationRuleService(ruleMapper, templateMapper);
        loginAs(7L, false);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** 构造租户 7 的 device_offline 规则；templateId 由用例指定。 */
    private NotificationRule rule(Long templateId) {
        NotificationRule rule = new NotificationRule();
        rule.setTenantId(7L);
        rule.setEventType("device_offline");
        rule.setTemplateId(templateId);
        rule.setEnabled(1);
        rule.setReceiverStrategyJson("{}");
        return rule;
    }

    /** 构造可通过绑定校验的模板：租户 7、device_offline、启用、已绑实例 3。 */
    private NotificationTemplate boundTemplate(Long id, Long tenantId, String code) {
        NotificationTemplate tpl = new NotificationTemplate();
        tpl.setId(id);
        tpl.setTenantId(tenantId);
        tpl.setTemplateCode(code);
        tpl.setEnabled(1);
        tpl.setChannelId(3L);
        return tpl;
    }

    @Test
    void addRuleRejectsMissingTemplateId() {
        NotificationRule rule = rule(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule));

        assertEquals("请选择绑定的消息模板", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsTemplateOfOtherTenant() {
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 999L, "device_offline"));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("绑定的模板不存在或不属于当前租户", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsTemplateOfWrongBizType() {
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "order_dispatch"));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("规则只能绑定设备离线通知模板", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsDisabledTemplate() {
        NotificationTemplate tpl = boundTemplate(9L, 7L, "device_offline");
        tpl.setEnabled(0);
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L)).thenReturn(tpl);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("绑定的模板已停用，请启用后再保存规则", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsUnboundTemplate() {
        NotificationTemplate tpl = boundTemplate(9L, 7L, "device_offline");
        tpl.setChannelId(null);
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L)).thenReturn(tpl);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("绑定的模板未配置渠道实例", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsNonOfflineEventType() {
        NotificationRule rule = rule(9L);
        rule.setEventType("stock_low");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule));

        assertEquals("当前仅支持设备离线通知规则", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void rejectsDuplicateEnabledRuleInSameTenant() {
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "device_offline"));
        when(ruleMapper.selectCount(any())).thenReturn(1L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("该事件类型已存在启用规则", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void insertsValidRule() {
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "device_offline"));
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.addRule(rule(9L));

        verify(ruleMapper).insert(any(NotificationRule.class));
    }

    @Test
    void updateRejectsCrossTenantAccess() {
        loginAs(1L, false);

        NotificationRule exist = new NotificationRule();
        exist.setId(43L);
        exist.setTenantId(7L);
        when(ruleMapper.selectById(43L)).thenReturn(exist);

        NotificationRule update = rule(9L);
        update.setId(43L);
        assertThrows(ServiceException.class, () -> service.updateRule(update));
        verify(ruleMapper, never()).updateById(any(NotificationRule.class));
    }

    @Test
    void updateExcludesSelfFromDuplicateCheck() {
        loginAs(7L, false);
        NotificationRule exist = new NotificationRule();
        exist.setId(43L);
        exist.setTenantId(7L);
        when(ruleMapper.selectById(43L)).thenReturn(exist);
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "device_offline"));
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        NotificationRule update = rule(9L);
        update.setId(43L);
        service.updateRule(update);

        assertEquals(7L, update.getTenantId());
        verify(ruleMapper).updateById(update);
    }

    @Test
    void updateIgnoresRequestBodyTenantForBinding() {
        loginAs(7L, false);
        NotificationRule exist = new NotificationRule();
        exist.setId(9L);
        exist.setTenantId(7L);
        exist.setEventType("device_offline");
        exist.setTemplateId(9L);
        when(ruleMapper.selectById(9L)).thenReturn(exist);
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "device_offline"));
        lenient().when(templateMapper.selectByIdIgnoreTenant(9L, 999L))
                .thenReturn(boundTemplate(9L, 999L, "device_offline"));
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        NotificationRule update = rule(9L);
        update.setId(9L);
        update.setTenantId(999L);
        service.updateRule(update);

        assertEquals(7L, update.getTenantId());
        verify(templateMapper).selectByIdIgnoreTenant(9L, 7L);
        verify(templateMapper, never()).selectByIdIgnoreTenant(9L, 999L);
        verify(ruleMapper).updateById(update);
    }

    @Test
    void addRuleForcesRequestBodyTenantToCurrentTenant() {
        loginAs(7L, false);
        NotificationRule rule = rule(9L);
        rule.setTenantId(999L);
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "device_offline"));
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.addRule(rule);

        ArgumentCaptor<NotificationRule> captor = ArgumentCaptor.forClass(NotificationRule.class);
        verify(ruleMapper).insert(captor.capture());
        assertEquals(7L, captor.getValue().getTenantId());
        verify(templateMapper).selectByIdIgnoreTenant(9L, 7L);
        verify(templateMapper, never()).selectByIdIgnoreTenant(9L, 999L);
    }

    @Test
    void addRuleAllowsSuperAdminExplicitTenant() {
        loginAs(1L, true);
        NotificationRule rule = rule(9L);
        rule.setTenantId(34L);
        when(templateMapper.selectByIdIgnoreTenant(9L, 34L))
                .thenReturn(boundTemplate(9L, 34L, "device_offline"));
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.addRule(rule);

        ArgumentCaptor<NotificationRule> captor = ArgumentCaptor.forClass(NotificationRule.class);
        verify(ruleMapper).insert(captor.capture());
        assertEquals(34L, captor.getValue().getTenantId());
        verify(templateMapper).selectByIdIgnoreTenant(9L, 34L);
        verify(templateMapper, never()).selectByIdIgnoreTenant(9L, 7L);
    }

    @Test
    void parseContactIdsAcceptsCanonicalJson() {
        NotificationRule rule = rule(9L);
        rule.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[15,16,17]}");

        assertEquals(List.of(15L, 16L, 17L), service.parseContactIds(rule));
    }

    @Test
    void parseContactIdsAcceptsLegacyUnquotedStrategy() {
        // 115 现网 rid1/rid7 历史格式：键名无引号，旧 Jackson 解析吞异常返回空列表导致无人可发
        NotificationRule rule = rule(9L);
        rule.setReceiverStrategyJson("{type: fixed, contactIds: [1]}");

        assertEquals(List.of(1L), service.parseContactIds(rule));
    }

    @Test
    void parseContactIdsReturnsEmptyForBlankStrategy() {
        NotificationRule rule = rule(9L);
        rule.setReceiverStrategyJson(null);
        assertEquals(List.of(), service.parseContactIds(rule));

        rule.setReceiverStrategyJson("   ");
        assertEquals(List.of(), service.parseContactIds(rule));
    }

    private void loginAs(Long tenantId, boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setTenantId(tenantId);
        user.setIsSuperAdmin(superAdmin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
