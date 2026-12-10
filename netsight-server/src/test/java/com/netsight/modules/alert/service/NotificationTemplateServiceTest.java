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
import static org.junit.jupiter.api.Assertions.assertTrue;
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

        assertEquals("该业务类型在当前租户下已存在模板", exception.getMessage());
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

        assertEquals("该业务类型在当前租户下已存在模板", exception.getMessage());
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

    // ---------- R19 短信模板保存校验（T6b） ----------

    private NotificationTemplate smsTemplate(Integer enabled, Integer specVersion, String renderSpecJson) {
        NotificationTemplate template = new NotificationTemplate();
        template.setTenantId(7L);
        template.setChannelType("sms");
        template.setChannelId(7L);
        template.setTemplateCode("device_offline");
        template.setEnabled(enabled);
        template.setSpecVersion(specVersion);
        template.setRenderSpecJson(renderSpecJson);
        return template;
    }

    @Test
    void rejectsEnabledSmsSpecWithoutProviderCode() {
        NotificationTemplate template = smsTemplate(1, 2, "{\"vars\":[]}");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertTrue(exception.getMessage().contains("短信供应商模板号未配置"), exception.getMessage());
        verify(templateMapper, never()).insert(any(NotificationTemplate.class));
    }

    @Test
    void draftSmsSpecWithoutCodeSavedWithNeedsConfig() {
        NotificationTemplate template = smsTemplate(0, 2, "{\"vars\":[]}");
        when(templateMapper.selectCount(any())).thenReturn(0L);

        service.addTemplate(template);

        ArgumentCaptor<NotificationTemplate> captor = ArgumentCaptor.forClass(NotificationTemplate.class);
        verify(templateMapper).insert(captor.capture());
        assertEquals(1, captor.getValue().getNeedsConfig());
        assertEquals(0, captor.getValue().getEnabled());
    }

    @Test
    void rejectsSmsVarSourceOutsideWhitelist() {
        String json = "{\"providerTemplateCode\":\"SMS_512061244\",\"vars\":["
                + "{\"provider\":\"x\",\"source\":\"not_a_real_var\"}]}";
        NotificationTemplate template = smsTemplate(1, 2, json);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertTrue(exception.getMessage().contains("第 1 行"), exception.getMessage());
        assertTrue(exception.getMessage().contains("白名单"), exception.getMessage());
        verify(templateMapper, never()).insert(any(NotificationTemplate.class));
    }

    @Test
    void rejectsDuplicateSmsProviderAndSource() {
        // 子场景①：provider 重复（source 不同）
        String duplicateProvider = "{\"providerTemplateCode\":\"SMS_512061244\",\"vars\":["
                + "{\"provider\":\"deviceName\",\"source\":\"device_name\"},"
                + "{\"provider\":\"deviceName\",\"source\":\"device_ip\"}]}";
        NotificationTemplate first = smsTemplate(1, 2, duplicateProvider);
        ServiceException providerEx = assertThrows(ServiceException.class,
                () -> service.addTemplate(first));
        // 简报规则 4d 逐字文案为“供应商变量名[xxx]重复”（不含英文 token），故按文案中的字段标签断言以区分 provider 重复
        assertTrue(providerEx.getMessage().contains("重复"), providerEx.getMessage());
        assertTrue(providerEx.getMessage().contains("供应商变量名"), providerEx.getMessage());

        // 子场景②：source 重复（provider 不同）
        String duplicateSource = "{\"providerTemplateCode\":\"SMS_512061244\",\"vars\":["
                + "{\"provider\":\"deviceName\",\"source\":\"device_name\"},"
                + "{\"provider\":\"deviceName2\",\"source\":\"device_name\"}]}";
        NotificationTemplate second = smsTemplate(1, 2, duplicateSource);
        ServiceException sourceEx = assertThrows(ServiceException.class,
                () -> service.addTemplate(second));
        // 简报规则 4e 逐字文案为“变量来源[xxx]重复”（不含英文 token），故按文案中的字段标签断言以区分 source 重复
        assertTrue(sourceEx.getMessage().contains("重复"), sourceEx.getMessage());
        assertTrue(sourceEx.getMessage().contains("变量来源"), sourceEx.getMessage());

        verify(templateMapper, never()).insert(any(NotificationTemplate.class));
    }

    @Test
    void acceptsValidSmsSpec() {
        String json = "{\"providerTemplateCode\":\"SMS_512061244\",\"vars\":["
                + "{\"provider\":\"deviceName\",\"source\":\"device_name\"},"
                + "{\"provider\":\"deviceIp\",\"source\":\"device_ip\"},"
                + "{\"provider\":\"time\",\"source\":\"time\"}]}";
        NotificationTemplate template = smsTemplate(1, 2, json);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        service.addTemplate(template);

        verify(templateMapper, times(1)).insert(any(NotificationTemplate.class));
    }

    @Test
    void wechatRowNotSubjectToSmsSpecValidation() {
        // 故意携带空模板号 + 非法 vars 的短信 spec，wechat 族必须直接放行到既有微信校验
        NotificationTemplate template = smsTemplate(1, 2,
                "{\"providerTemplateCode\":\"\",\"vars\":[{\"provider\":\"\",\"source\":\"bad\"}]}");
        template.setChannelType("wechat");
        template.setContent(VALID_WECHAT_CONTENT);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        service.addTemplate(template);

        verify(templateMapper, times(1)).insert(any(NotificationTemplate.class));
    }

    // ---------- T12-G：update 回落与错误优先级回归（T6b 评审 M2/M3，恰好 4 个） ----------

    @Test
    void updateFallsBackToExistingValidSpecWhenValidationFieldsNull() {
        // exist：启用行 + specV2 + 合法三行映射 + 模板号已配置
        NotificationTemplate exist = smsTemplate(1, 2,
                "{\"providerTemplateCode\":\"SMS_512061244\",\"vars\":["
                        + "{\"provider\":\"deviceName\",\"source\":\"device_name\"},"
                        + "{\"provider\":\"deviceIp\",\"source\":\"device_ip\"},"
                        + "{\"provider\":\"time\",\"source\":\"time\"}]}");
        exist.setId(43L);
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        // 入参仅 id/channelId/业务类型/渠道族/templateName/content；enabled/specVersion/renderSpecJson 全 null，靠 exist 回落
        NotificationTemplate update = new NotificationTemplate();
        update.setId(43L);
        update.setChannelId(7L);
        update.setTemplateCode("device_offline");
        update.setChannelType("sms");
        update.setTemplateName("设备离线通知");
        update.setContent("更新后的短信内容");

        service.updateTemplate(update);

        verify(templateMapper).updateById(update);
    }

    @Test
    void updateRejectsWhenExistingEnabledRowMissingTemplateCodeAndInputFieldsNull() {
        // exist：启用行但模板号为空（renderSpecJson 合法）；入参校验字段全 null，应按 exist 回落仍被拒，防部分更新绕过
        NotificationTemplate exist = smsTemplate(1, 2, "{\"vars\":[]}");
        exist.setId(43L);
        when(templateMapper.selectById(43L)).thenReturn(exist);

        // 仅 id/channelId（服务强制）/content；channelType/templateCode/enabled/specVersion/renderSpecJson 全 null 走 exist 回落
        NotificationTemplate update = new NotificationTemplate();
        update.setId(43L);
        update.setChannelId(7L);
        update.setContent("仅修改内容");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.updateTemplate(update));

        // 生产逐字文案为“短信供应商模板号未配置”（追加件散文词序“供应商短信…”为笔误，语义同一分支）
        assertTrue(exception.getMessage().contains("短信供应商模板号未配置"), exception.getMessage());
        verify(templateMapper, never()).updateById(any(NotificationTemplate.class));
    }

    @Test
    void updateDraftBlankTemplateCodeWritesNeedsConfigOneViaFallback() {
        // exist：enabled=0 草稿、模板号空、needsConfig=null；specVersion/renderSpecJson 由 exist 回落
        NotificationTemplate exist = smsTemplate(0, 2, "{\"vars\":[]}");
        exist.setId(43L);
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        // 入参仅改 content 并显式携带 enabled=0：服务不把 effectiveEnabled 回写部分更新实体，
        // captor 要钉住落库 enabled=0 需入参自带（MyBatis-Plus NOT_NULL 策略下 null 字段本就不更新列）
        NotificationTemplate update = new NotificationTemplate();
        update.setId(43L);
        update.setChannelId(7L);
        update.setTemplateCode("device_offline");
        update.setChannelType("sms");
        update.setEnabled(0);
        update.setContent("草稿内容更新");

        service.updateTemplate(update);

        ArgumentCaptor<NotificationTemplate> captor = ArgumentCaptor.forClass(NotificationTemplate.class);
        verify(templateMapper).updateById(captor.capture());
        assertEquals(1, captor.getValue().getNeedsConfig());
        assertEquals(0, captor.getValue().getEnabled());
    }

    // ---------- T6c：模板号补齐后 needs_config 必须归零 ----------

    @Test
    void updateFilledCodeClearsNeedsConfigOne() {
        // exist 启用行仍带旧 needs=1，update 补齐模板号后必须清零，否则派发被永久拦截
        NotificationTemplate exist = smsTemplate(1, 2,
                "{\"vars\":[]}");
        exist.setId(43L);
        exist.setNeedsConfig(1);
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        NotificationTemplate update = new NotificationTemplate();
        update.setId(43L);
        update.setChannelId(7L);
        update.setTemplateCode("device_offline");
        update.setChannelType("sms");
        update.setEnabled(1);
        update.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_X\",\"vars\":[]}");

        service.updateTemplate(update);

        ArgumentCaptor<NotificationTemplate> captor = ArgumentCaptor.forClass(NotificationTemplate.class);
        verify(templateMapper).updateById(captor.capture());
        assertEquals(0, captor.getValue().getNeedsConfig());
    }

    @Test
    void draftWithCodeStillClearsNeedsConfig() {
        // 草稿补齐模板号同样必须清零：草稿转正后不应再显示「待配置」
        NotificationTemplate exist = smsTemplate(0, 2, "{\"vars\":[]}");
        exist.setId(43L);
        exist.setNeedsConfig(1);
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(templateMapper.selectCount(any())).thenReturn(0L);

        NotificationTemplate update = new NotificationTemplate();
        update.setId(43L);
        update.setChannelId(7L);
        update.setTemplateCode("device_offline");
        update.setChannelType("sms");
        update.setEnabled(0);
        update.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_Y\",\"vars\":[]}");

        service.updateTemplate(update);

        ArgumentCaptor<NotificationTemplate> captor = ArgumentCaptor.forClass(NotificationTemplate.class);
        verify(templateMapper).updateById(captor.capture());
        assertEquals(0, captor.getValue().getNeedsConfig());
        assertEquals(0, captor.getValue().getEnabled());
    }

    @Test
    void enabledRowWithMalformedJsonReportsTemplateCodeMissingPriority() {
        // M3 锁定：启用行 + 坏 JSON + 空模板号 → 模板号检查优先于 JSON 语法解析，报模板号未配置（fail-closed）
        NotificationTemplate template = smsTemplate(1, 2, "{not-json");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertTrue(exception.getMessage().contains("短信供应商模板号未配置"), exception.getMessage());
        verify(templateMapper, never()).insert(any(NotificationTemplate.class));
    }

    private void loginAs(Long tenantId, boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setTenantId(tenantId);
        user.setIsSuperAdmin(superAdmin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
