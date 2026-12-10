package com.netsight.modules.alert.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.alert.channel.WechatTemplatePayload;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationRuleMapper;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.BizTypeRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 消息模板服务
 * 模板 CRUD（租户隔离）+ 模板内容渲染（{{var}} 占位符替换）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationTemplateService {

    private static final Pattern VAR_PATTERN = Pattern.compile("\\{\\{\\s*(\\w+?)\\s*}}");
    private static final int MAX_WECHAT_CONTENT_BYTES = 8 * 1024;
    private static final int MAX_WECHAT_FIELDS = 30;
    private static final Pattern WECHAT_FIELD_KEY = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*$");

    private final NotificationTemplateMapper templateMapper;
    private final ObjectMapper objectMapper;
    private final NotifyChannelService notifyChannelService;
    private final NotificationRuleMapper ruleMapper;

    /**
     * 分页查询模板（租户隔离）
     */
    public PageResult<NotificationTemplate> pageTemplate(long pageNum, long pageSize, String templateName, String channelType, Long tenantId) {
        Page<NotificationTemplate> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<NotificationTemplate> wrapper = new LambdaQueryWrapper<NotificationTemplate>()
                .like(StringUtils.hasText(templateName), NotificationTemplate::getTemplateName, templateName)
                .eq(StringUtils.hasText(channelType), NotificationTemplate::getChannelType, channelType);
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(NotificationTemplate::getTenantId, SecurityUtils.getTenantId());
        } else if (tenantId != null) {
            wrapper.eq(NotificationTemplate::getTenantId, tenantId);
        }
        wrapper.orderByDesc(NotificationTemplate::getId);
        Page<NotificationTemplate> result = templateMapper.selectPage(page, wrapper);
        return PageResult.of(result.getTotal(), result.getRecords());
    }

    /**
     * 新增模板。
     * 1:1:1 收口后唯一性约束为 (tenantId, templateCode)：一个场景编码在一个租户下至多一条启用模板行；
     * 渠道实例由模板行 channel_id 绑定，channelId 非空与渠道可用性校验见下。
     */
    public void addTemplate(NotificationTemplate template) {
        if (template.getChannelId() == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "模板必须绑定通道实例（channelId 不能为空）");
        }
        validateBizTypeAndFamily(template.getTemplateCode(), template.getChannelType());
        validateWechatContent(template.getChannelType(), template.getContent());
        if (SecurityUtils.isSuperAdmin()) {
            if (template.getTenantId() == null) {
                template.setTenantId(SecurityUtils.getTenantId());
            }
        } else {
            template.setTenantId(SecurityUtils.getTenantId());
        }
        notifyChannelService.assertChannelUsable(template.getChannelId(), template.getTenantId());
        Long count = templateMapper.selectCount(new LambdaQueryWrapper<NotificationTemplate>()
                .eq(NotificationTemplate::getTemplateCode, template.getTemplateCode())
                .eq(NotificationTemplate::getTenantId, template.getTenantId()));
        if (count != null && count > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该场景在当前租户下已存在模板");
        }
        templateMapper.insert(template);
    }

    /**
     * 修改模板（仅本租户，超管不限；必须绑定通道实例，无类型兜底）
     */
    public void updateTemplate(NotificationTemplate template) {
        NotificationTemplate exist = templateMapper.selectById(template.getId());
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "模板不存在");
        }
        checkTenantPermission(exist.getTenantId());
        if (template.getChannelId() == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "模板必须绑定通道实例（channelId 不能为空）");
        }
        // 模板归属租户锁定为原记录租户，防止通过更新把模板挂到其他租户
        template.setTenantId(exist.getTenantId());
        // 唯一性校验与新增同口径：(tenantId, templateCode)，排除自身；不过滤 enabled
        String effectiveCode = StringUtils.hasText(template.getTemplateCode())
                ? template.getTemplateCode() : exist.getTemplateCode();
        String effectiveChannelType = StringUtils.hasText(template.getChannelType())
                ? template.getChannelType() : exist.getChannelType();
        // 系统内置模板（login_code）：旧行或生效编码命中即锁定编码与渠道族，防止改名绕过
        boolean builtin = BizTypeRegistry.isSystemBuiltin(exist.getTemplateCode())
                || BizTypeRegistry.isSystemBuiltin(effectiveCode);
        if (builtin) {
            if (!exist.getTemplateCode().equals(effectiveCode)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "系统内置模板编码不可修改");
            }
            if (!exist.getChannelType().equals(effectiveChannelType)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "系统内置模板渠道类型不可修改");
            }
        }
        validateBizTypeAndFamily(effectiveCode, effectiveChannelType);
        Long duplicateCount = templateMapper.selectCount(new LambdaQueryWrapper<NotificationTemplate>()
                .eq(NotificationTemplate::getTemplateCode, effectiveCode)
                .eq(NotificationTemplate::getTenantId, exist.getTenantId())
                .ne(NotificationTemplate::getId, template.getId()));
        if (duplicateCount != null && duplicateCount > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该场景在当前租户下已存在模板");
        }
        notifyChannelService.assertChannelUsable(template.getChannelId(), exist.getTenantId());
        validateWechatContent(effectiveChannelType, template.getContent());
        templateMapper.updateById(template);
    }

    /**
     * 删除模板（仅本租户，超管不限）
     */
    public void deleteTemplate(Long id) {
        NotificationTemplate exist = templateMapper.selectById(id);
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "模板不存在");
        }
        checkTenantPermission(exist.getTenantId());
        if (BizTypeRegistry.isSystemBuiltin(exist.getTemplateCode())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "系统内置模板不可删除");
        }
        Long bound = ruleMapper.selectCount(new LambdaQueryWrapper<NotificationRule>()
                .eq(NotificationRule::getTemplateId, id));
        if (bound != null && bound > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该模板已被通知规则绑定，请先解除规则绑定后再删除");
        }
        templateMapper.deleteById(id);
    }

    /**
     * 模板内容渲染：{{device_name}} → 变量值
     */
    public static String render(String content, Map<String, Object> vars) {
        if (content == null || vars == null || vars.isEmpty()) {
            return content;
        }
        Matcher matcher = VAR_PATTERN.matcher(content);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            Object value = vars.get(key);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(value == null ? "" : String.valueOf(value)));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /** 业务类型必须在白名单；渠道族必须是该业务允许的族。 */
    private void validateBizTypeAndFamily(String templateCode, String channelType) {
        if (!BizTypeRegistry.isSupported(templateCode)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "不支持的模板业务类型: " + templateCode);
        }
        if (!StringUtils.hasText(channelType)
                || !BizTypeRegistry.allowedFamilies(templateCode).contains(channelType)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "模板渠道类型[" + channelType + "]不被业务类型[" + templateCode + "]允许");
        }
    }

    /**
     * 微信模板 content 必须是描述符 JSON：templateId/url/fields[{key,value,default}]。
     * 空 content 对微信通道视为错误（历史 115 空 content 由数据脚本修正）。
     */
    private void validateWechatContent(String channelType, String content) {
        if (!"wechat".equals(channelType)) {
            return;
        }
        if (!StringUtils.hasText(content)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "微信模板内容不能为空");
        }
        if (content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_WECHAT_CONTENT_BYTES) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "微信模板内容不能超过 8KB");
        }
        try {
            WechatTemplatePayload.Descriptor descriptor =
                    objectMapper.readValue(content, WechatTemplatePayload.Descriptor.class);
            if (descriptor.getFields() == null || descriptor.getFields().isEmpty()) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "微信模板字段不能为空");
            }
            if (descriptor.getFields().size() > MAX_WECHAT_FIELDS) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "微信模板字段过多");
            }
            for (WechatTemplatePayload.Field field : descriptor.getFields()) {
                if (field == null || !StringUtils.hasText(field.getKey())
                        || !WECHAT_FIELD_KEY.matcher(field.getKey()).matches()) {
                    throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                            "微信模板字段名不合法: " + (field == null ? null : field.getKey()));
                }
                if (!StringUtils.hasText(field.getValue())) {
                    throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                            "微信模板字段变量不能为空: " + field.getKey());
                }
            }
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "微信模板内容必须是合法 JSON");
        }
    }

    /**
     * 数据隔离校验：非超管不能操作其他租户模板
     */    private void checkTenantPermission(Long targetTenantId) {
        if (!SecurityUtils.isSuperAdmin() && !targetTenantId.equals(SecurityUtils.getTenantId())) {
            throw new ServiceException(ResultCode.FORBIDDEN);
        }
    }
}
