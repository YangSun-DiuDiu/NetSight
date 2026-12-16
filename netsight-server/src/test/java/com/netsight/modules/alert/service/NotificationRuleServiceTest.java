package com.netsight.modules.alert.service;

import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.mapper.NotificationRuleMapper;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 规则只负责"事件类型 + 接收人 + 是否启用"，不再绑定模板/渠道。
 */
@ExtendWith(MockitoExtension.class)
class NotificationRuleServiceTest {

    @Mock
    private NotificationRuleMapper ruleMapper;

    private NotificationRuleService service;

    @BeforeEach
    void setUp() {
        service = new NotificationRuleService(ruleMapper);
        loginAs(7L, false);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private NotificationRule rule() {
        NotificationRule rule = new NotificationRule();
        rule.setTenantId(7L);
        rule.setEventType("device_offline");
        rule.setEnabled(1);
        rule.setReceiverStrategyJson("{}");
        return rule;
    }

    @Test
    void addRuleRejectsNonOfflineEventType() {
        NotificationRule rule = rule();
        rule.setEventType("stock_low");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule));

        assertEquals("当前仅支持设备离线通知规则", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void rejectsDuplicateEnabledRuleInSameTenant() {
        when(ruleMapper.selectCount(any())).thenReturn(1L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule()));

        assertEquals("该事件类型已存在启用规则", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void insertsValidRule() {
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.addRule(rule());

        verify(ruleMapper).insert(any(NotificationRule.class));
    }

    @Test
    void updateRejectsCrossTenantAccess() {
        loginAs(1L, false);

        NotificationRule exist = new NotificationRule();
        exist.setId(43L);
        exist.setTenantId(7L);
        when(ruleMapper.selectById(43L)).thenReturn(exist);

        NotificationRule update = rule();
        update.setId(43L);
        assertThrows(ServiceException.class, () -> service.updateRule(update));
        verify(ruleMapper, never()).updateById(any(NotificationRule.class));
    }

    @Test
    void updateExcludesSelfFromDuplicateCheck() {
        NotificationRule exist = new NotificationRule();
        exist.setId(43L);
        exist.setTenantId(7L);
        when(ruleMapper.selectById(43L)).thenReturn(exist);
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        NotificationRule update = rule();
        update.setId(43L);
        service.updateRule(update);

        assertEquals(7L, update.getTenantId());
        verify(ruleMapper).updateById(update);
    }

    @Test
    void updateIgnoresRequestBodyTenant() {
        NotificationRule exist = new NotificationRule();
        exist.setId(9L);
        exist.setTenantId(7L);
        when(ruleMapper.selectById(9L)).thenReturn(exist);
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        NotificationRule update = rule();
        update.setId(9L);
        update.setTenantId(999L);
        service.updateRule(update);

        assertEquals(7L, update.getTenantId());
        verify(ruleMapper).updateById(update);
    }

    @Test
    void addRuleForcesRequestBodyTenantToCurrentTenant() {
        NotificationRule rule = rule();
        rule.setTenantId(999L);
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.addRule(rule);

        ArgumentCaptor<NotificationRule> captor = ArgumentCaptor.forClass(NotificationRule.class);
        verify(ruleMapper).insert(captor.capture());
        assertEquals(7L, captor.getValue().getTenantId());
    }

    @Test
    void addRuleAllowsSuperAdminExplicitTenant() {
        loginAs(1L, true);
        NotificationRule rule = rule();
        rule.setTenantId(34L);
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.addRule(rule);

        ArgumentCaptor<NotificationRule> captor = ArgumentCaptor.forClass(NotificationRule.class);
        verify(ruleMapper).insert(captor.capture());
        assertEquals(34L, captor.getValue().getTenantId());
    }

    @Test
    void addRuleDefaultsSendIntervalTo24Hours() {
        when(ruleMapper.selectCount(any())).thenReturn(0L);
        NotificationRule rule = rule();
        rule.setSendIntervalMinutes(null);

        service.addRule(rule);

        ArgumentCaptor<NotificationRule> captor = ArgumentCaptor.forClass(NotificationRule.class);
        verify(ruleMapper).insert(captor.capture());
        assertEquals(1440, captor.getValue().getSendIntervalMinutes());
    }

    @Test
    void addRuleRejectsSendIntervalOutOfRange() {
        NotificationRule negative = rule();
        negative.setSendIntervalMinutes(-1);
        ServiceException e1 = assertThrows(ServiceException.class, () -> service.addRule(negative));
        assertEquals("发送频率需在 0~10080 分钟之间（0 表示不限制）", e1.getMessage());

        NotificationRule tooLarge = rule();
        tooLarge.setSendIntervalMinutes(10081);
        assertThrows(ServiceException.class, () -> service.addRule(tooLarge));
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleAllowsZeroSendInterval() {
        when(ruleMapper.selectCount(any())).thenReturn(0L);
        NotificationRule rule = rule();
        rule.setSendIntervalMinutes(0);

        service.addRule(rule);

        ArgumentCaptor<NotificationRule> captor = ArgumentCaptor.forClass(NotificationRule.class);
        verify(ruleMapper).insert(captor.capture());
        assertEquals(0, captor.getValue().getSendIntervalMinutes());
    }

    @Test
    void updateRuleKeepsExistingSendIntervalWhenMissing() {
        NotificationRule exist = new NotificationRule();
        exist.setId(43L);
        exist.setTenantId(7L);
        exist.setSendIntervalMinutes(30);
        when(ruleMapper.selectById(43L)).thenReturn(exist);
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        NotificationRule update = rule();
        update.setId(43L);
        update.setSendIntervalMinutes(null);
        service.updateRule(update);

        assertEquals(30, update.getSendIntervalMinutes());
        verify(ruleMapper).updateById(update);
    }

    @Test
    void parseContactIdsAcceptsCanonicalJson() {
        NotificationRule rule = rule();
        rule.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[15,16,17]}");

        assertEquals(List.of(15L, 16L, 17L), service.parseContactIds(rule));
    }

    @Test
    void parseContactIdsAcceptsLegacyUnquotedStrategy() {
        // 115 现网 rid1/rid7 历史格式：键名无引号，旧 Jackson 解析吞异常返回空列表导致无人可发
        NotificationRule rule = rule();
        rule.setReceiverStrategyJson("{type: fixed, contactIds: [1]}");

        assertEquals(List.of(1L), service.parseContactIds(rule));
    }

    @Test
    void parseContactIdsReturnsEmptyForBlankStrategy() {
        NotificationRule rule = rule();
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
