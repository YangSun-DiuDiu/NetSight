package com.netsight.modules.alert.service;

import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
import com.netsight.modules.alert.entity.MessageScene;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.mapper.MessageSceneMapper;
import com.netsight.modules.alert.mapper.NotificationRuleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationRuleServiceTest {

    @Mock
    private NotificationRuleMapper ruleMapper;

    @Mock
    private MessageSceneMapper sceneMapper;

    private NotificationRuleService service;

    @BeforeEach
    void setUp() {
        service = new NotificationRuleService(ruleMapper, sceneMapper, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private NotificationRule rule(String sceneCode) {
        NotificationRule rule = new NotificationRule();
        rule.setTenantId(7L);
        rule.setEventType("device_offline");
        rule.setSceneCode(sceneCode);
        rule.setEnabled(1);
        return rule;
    }

    private MessageScene enabledScene() {
        MessageScene scene = new MessageScene();
        scene.setSceneCode("tpl_device_offline");
        scene.setEnabled(1);
        return scene;
    }

    @Test
    void rejectsBlankSceneCode() {
        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(null)));

        assertEquals("场景编码不能为空", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void rejectsMissingScene() {
        when(sceneMapper.selectById("tpl_not_exist")).thenReturn(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule("tpl_not_exist")));

        assertEquals("场景不存在或已停用: tpl_not_exist", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void rejectsDisabledScene() {
        MessageScene disabled = enabledScene();
        disabled.setEnabled(0);
        when(sceneMapper.selectById("tpl_device_offline")).thenReturn(disabled);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule("tpl_device_offline")));

        assertEquals("场景不存在或已停用: tpl_device_offline", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void rejectsDuplicateEnabledRuleInSameTenant() {
        when(sceneMapper.selectById("tpl_device_offline")).thenReturn(enabledScene());
        when(ruleMapper.selectCount(any())).thenReturn(1L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule("tpl_device_offline")));

        assertEquals("该事件类型已存在启用规则", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void insertsValidRule() {
        when(sceneMapper.selectById("tpl_device_offline")).thenReturn(enabledScene());
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.addRule(rule("tpl_device_offline"));

        verify(ruleMapper).insert(any(NotificationRule.class));
    }

    @Test
    void updateRejectsCrossTenantAccess() {
        loginAs(1L, false);

        NotificationRule exist = new NotificationRule();
        exist.setId(43L);
        exist.setTenantId(7L);
        when(ruleMapper.selectById(43L)).thenReturn(exist);

        NotificationRule update = rule("tpl_device_offline");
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
        when(sceneMapper.selectById("tpl_device_offline")).thenReturn(enabledScene());
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        NotificationRule update = rule("tpl_device_offline");
        update.setId(43L);
        service.updateRule(update);

        assertEquals(7L, update.getTenantId());
        verify(ruleMapper).updateById(update);
    }

    private void loginAs(Long tenantId, boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setTenantId(tenantId);
        user.setIsSuperAdmin(superAdmin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
