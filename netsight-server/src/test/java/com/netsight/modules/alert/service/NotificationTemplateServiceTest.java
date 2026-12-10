package com.netsight.modules.alert.service;

import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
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
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationTemplateServiceTest {

    private static final String VALID_WECHAT_CONTENT =
            "{\"templateId\":\"tpl\",\"url\":\"http://www.netsightplus.cn/m/orders\","
                    + "\"fields\":[{\"key\":\"thing2\",\"value\":\"{{device_name}}\",\"default\":\"未知设备\"}]}";

    @Mock
    private NotificationTemplateMapper templateMapper;

    @Mock
    private NotifyChannelService notifyChannelService;

    @Mock
    private NotificationRuleMapper ruleMapper;

    private NotificationTemplateService service;

    @BeforeEach
    void setUp() {
        service = new NotificationTemplateService(
                templateMapper, JsonMapper.builder().build(), notifyChannelService, ruleMapper);
        loginAs(7L, false);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private NotificationTemplate wechatTemplate(String content) {
        NotificationTemplate template = new NotificationTemplate();
        template.setTenantId(7L);
        template.setChannelType("wechat");
        template.setChannelId(7L);
        template.setTemplateCode("device_offline");
        template.setContent(content);
        return template;
    }

    @Test
    void rejectsInvalidWechatTemplateJson() {
        NotificationTemplate template = wechatTemplate("not-json");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertEquals("微信模板内容必须是合法 JSON", exception.getMessage());
    }

    @Test
    void rejectsBlankWechatTemplateContent() {
        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(wechatTemplate("")));

        assertEquals("微信模板内容不能为空", exception.getMessage());
    }

    @Test
    void rejectsWechatTemplateWithoutFields() {
        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(wechatTemplate("{\"templateId\":\"tpl\"}")));

        assertEquals("微信模板字段不能为空", exception.getMessage());
    }

    @Test
    void rejectsIllegalWechatFieldKey() {
        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(wechatTemplate(
                        "{\"fields\":[{\"key\":\"thing-2\",\"value\":\"{{device_name}}\"}]}")));

        assertEquals("微信模板字段名不合法: thing-2", exception.getMessage());
    }

    @Test
    void acceptsValidWechatDescriptor() {
        NotificationTemplate template = wechatTemplate(VALID_WECHAT_CONTENT);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        service.addTemplate(template);

        verify(templateMapper, times(1)).insert(template);
    }

    @Test
    void rejectsDuplicateSceneInSameTenant() {
        NotificationTemplate template = wechatTemplate(VALID_WECHAT_CONTENT);
        when(templateMapper.selectCount(any())).thenReturn(1L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertEquals("该场景在当前租户下已存在模板", exception.getMessage());
        verify(templateMapper, never()).insert(any(NotificationTemplate.class));
    }

    @Test
    void rejectsChannelOfAnotherTenantOnAdd() {
        NotificationTemplate template = wechatTemplate(VALID_WECHAT_CONTENT);
        doThrow(new ServiceException("绑定的通道不存在、未启用或不属于当前租户"))
                .when(notifyChannelService).assertChannelUsable(7L, 7L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertEquals("绑定的通道不存在、未启用或不属于当前租户", exception.getMessage());
    }

    @Test
    void updateTemplateLocksExistingTenantBeforeChannelValidation() {
        LoginUser user = new LoginUser();
        user.setTenantId(7L);
        user.setIsSuperAdmin(false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));

        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(43L);
        exist.setTenantId(7L);
        exist.setChannelType("wechat");
        exist.setChannelId(7L);
        exist.setTemplateCode("device_offline");
        when(templateMapper.selectById(43L)).thenReturn(exist);

        NotificationTemplate update = new NotificationTemplate();
        update.setId(43L);
        update.setTenantId(1L);
        update.setChannelType("wechat");
        update.setChannelId(20L);
        update.setContent(VALID_WECHAT_CONTENT);

        service.updateTemplate(update);

        assertEquals(7L, update.getTenantId());
        verify(notifyChannelService).assertChannelUsable(20L, 7L);
        verify(templateMapper).updateById(update);
    }

    @Test
    void updateRejectsSceneOccupiedByAnotherTemplateInSameTenant() {
        LoginUser user = new LoginUser();
        user.setTenantId(7L);
        user.setIsSuperAdmin(false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));

        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(43L);
        exist.setTenantId(7L);
        exist.setChannelType("wechat");
        exist.setChannelId(7L);
        exist.setTemplateCode("device_offline");
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(templateMapper.selectCount(any())).thenReturn(1L);

        NotificationTemplate update = new NotificationTemplate();
        update.setId(43L);
        update.setChannelType("wechat");
        update.setChannelId(7L);
        update.setTemplateCode("order_dispatch");
        update.setContent(VALID_WECHAT_CONTENT);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.updateTemplate(update));

        assertEquals("该场景在当前租户下已存在模板", exception.getMessage());
        verify(templateMapper, never()).updateById(any(NotificationTemplate.class));
    }

    @Test
    void updateAllowsKeepingOwnSceneCode() {
        LoginUser user = new LoginUser();
        user.setTenantId(7L);
        user.setIsSuperAdmin(false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));

        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(43L);
        exist.setTenantId(7L);
        exist.setChannelType("wechat");
        exist.setChannelId(7L);
        exist.setTemplateCode("device_offline");
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        NotificationTemplate update = new NotificationTemplate();
        update.setId(43L);
        update.setChannelType("wechat");
        update.setChannelId(7L);
        update.setTemplateCode("device_offline");
        update.setContent(VALID_WECHAT_CONTENT);

        service.updateTemplate(update);

        verify(templateMapper).updateById(update);
    }

    @Test
    void rejectsUnsupportedBizTypeOnAdd() {
        NotificationTemplate template = wechatTemplate(VALID_WECHAT_CONTENT);
        template.setTemplateCode("stock_low");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertEquals("不支持的模板业务类型: stock_low", exception.getMessage());
        verify(templateMapper, never()).insert(any(NotificationTemplate.class));
    }

    @Test
    void rejectsFamilyNotAllowedForBizType() {
        NotificationTemplate template = wechatTemplate(VALID_WECHAT_CONTENT);
        template.setTemplateCode("login_code"); // login_code 仅允许 sms

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertEquals("模板渠道类型[wechat]不被业务类型[login_code]允许", exception.getMessage());
    }

    @Test
    void updateRejectsChangingBuiltinTemplateCode() {
        loginAs(1L, false);
        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(1L);
        exist.setTenantId(1L);
        exist.setTemplateCode("login_code");
        exist.setChannelType("sms");
        exist.setChannelId(3L);
        when(templateMapper.selectById(1L)).thenReturn(exist);

        NotificationTemplate update = new NotificationTemplate();
        update.setId(1L);
        update.setTemplateCode("device_offline");
        update.setChannelType("sms");
        update.setChannelId(3L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.updateTemplate(update));

        assertEquals("系统内置模板编码不可修改", exception.getMessage());
        verify(templateMapper, never()).updateById(any(NotificationTemplate.class));
    }

    @Test
    void deleteRejectsBuiltinLoginCodeTemplate() {
        loginAs(1L, false);
        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(1L);
        exist.setTenantId(1L);
        exist.setTemplateCode("login_code");
        exist.setChannelType("sms");
        when(templateMapper.selectById(1L)).thenReturn(exist);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.deleteTemplate(1L));

        assertEquals("系统内置模板不可删除", exception.getMessage());
        verify(templateMapper, never()).deleteById(any());
    }

    @Test
    void deleteRejectsTemplateBoundByRule() {
        loginAs(7L, false);
        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(43L);
        exist.setTenantId(7L);
        exist.setTemplateCode("device_offline");
        exist.setChannelType("wechat");
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(ruleMapper.selectCount(any())).thenReturn(1L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.deleteTemplate(43L));

        assertEquals("该模板已被通知规则绑定，请先解除规则绑定后再删除", exception.getMessage());
        verify(templateMapper, never()).deleteById(any());
    }

    @Test
    void deleteAllowsUnboundTemplate() {
        loginAs(7L, false);
        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(43L);
        exist.setTenantId(7L);
        exist.setTemplateCode("device_offline");
        exist.setChannelType("wechat");
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.deleteTemplate(43L);

        verify(templateMapper).deleteById(43L);
    }

    @Test
    void updateRejectsChangingBuiltinTemplateFamily() {
        loginAs(1L, false);
        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(1L);
        exist.setTenantId(1L);
        exist.setTemplateCode("login_code");
        exist.setChannelType("sms");
        exist.setChannelId(3L);
        when(templateMapper.selectById(1L)).thenReturn(exist);

        NotificationTemplate update = new NotificationTemplate();
        update.setId(1L);
        update.setChannelType("wechat");
        update.setChannelId(3L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.updateTemplate(update));

        assertEquals("系统内置模板渠道类型不可修改", exception.getMessage());
        verify(templateMapper, never()).updateById(any(NotificationTemplate.class));
    }

    @Test
    void addTemplateForcesRequestBodyTenantToCurrentTenant() {
        loginAs(7L, false);
        NotificationTemplate template = wechatTemplate(VALID_WECHAT_CONTENT);
        template.setTenantId(999L);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        service.addTemplate(template);

        ArgumentCaptor<NotificationTemplate> captor = ArgumentCaptor.forClass(NotificationTemplate.class);
        verify(templateMapper).insert(captor.capture());
        assertEquals(7L, captor.getValue().getTenantId());
        verify(notifyChannelService).assertChannelUsable(7L, 7L);
        verify(notifyChannelService, never()).assertChannelUsable(7L, 999L);
    }

    @Test
    void addTemplateAllowsSuperAdminExplicitTenant() {
        loginAs(1L, true);
        NotificationTemplate template = wechatTemplate(VALID_WECHAT_CONTENT);
        template.setTenantId(34L);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        service.addTemplate(template);

        ArgumentCaptor<NotificationTemplate> captor = ArgumentCaptor.forClass(NotificationTemplate.class);
        verify(templateMapper).insert(captor.capture());
        assertEquals(34L, captor.getValue().getTenantId());
        verify(notifyChannelService).assertChannelUsable(7L, 34L);
    }

    private void loginAs(Long tenantId, boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setTenantId(tenantId);
        user.setIsSuperAdmin(superAdmin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
