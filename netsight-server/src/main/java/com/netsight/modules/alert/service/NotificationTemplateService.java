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
import com.netsight.modules.alert.message.BizVariableRegistry;
import com.netsight.modules.alert.message.render.SmsTemplateSpec;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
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
     * 1:1:1 收口后唯一性约束为 (tenantId, templateCode)：一个业务类型编码在一个租户下至多一条模板行（新增/修改计数均不过滤 enabled）；
     * 渠道实例由模板行 channel_id 绑定，channelId 非空与渠道可用性校验见下。
     */
    public void addTemplate(NotificationTemplate template) {
        if (template.getChannelId() == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "模板必须绑定通道实例（channelId 不能为空）");
        }
        validateBizTypeAndFamily(template.getTemplateCode(), template.getChannelType());
        validateSmsSpecOnSave(template.getTemplateCode(), template.getChannelType(),
                template.getEnabled(), template.getSpecVersion(), template.getRenderSpecJson(), template);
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
                    "该业务类型在当前租户下已存在模板");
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
        // R19 短信校验的有效字段：入参缺省/空白时回落原记录，避免部分更新绕过保存校验
        Integer effectiveEnabled = template.getEnabled() != null ? template.getEnabled() : exist.getEnabled();
        Integer effectiveSpecVersion = template.getSpecVersion() != null
                ? template.getSpecVersion() : exist.getSpecVersion();
        String effectiveRenderSpecJson = StringUtils.hasText(template.getRenderSpecJson())
                ? template.getRenderSpecJson() : exist.getRenderSpecJson();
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
        validateSmsSpecOnSave(effectiveCode, effectiveChannelType, effectiveEnabled,
                effectiveSpecVersion, effectiveRenderSpecJson, template);
        Long duplicateCount = templateMapper.selectCount(new LambdaQueryWrapper<NotificationTemplate>()
                .eq(NotificationTemplate::getTemplateCode, effectiveCode)
                .eq(NotificationTemplate::getTenantId, exist.getTenantId())
                .ne(NotificationTemplate::getId, template.getId()));
        if (duplicateCount != null && duplicateCount > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该业务类型在当前租户下已存在模板");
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
     * R19 短信模板保存校验（仅保存期，不改动 SmsTemplateSpec/渲染/发送链路）。
     * <p>触发：channelType=sms 且（specVersion=2 或 renderSpecJson 非空白）；wechat/pushplus 直接放行。
     * <ul>
     *   <li>启用行（enabled null 按启用 fail-closed）必须有供应商模板号，否则拒绝；草稿 enabled=0 允许空号，
     *       且入参 needsConfig 为 null 时自动置 1（显式传值不覆盖）。</li>
     *   <li>有号时 needsConfig 归零（覆盖显式传值），保证草稿转正/补号后不再拦截。</li>
     *   <li>vars 逐行诊断：provider/source 非空、source 命中 BizVariableRegistry 白名单、provider/source 不重复，
     *       错误信息带“第 N 行”与实际值。SmsTemplateSpec.from 会静默跳过空白行，故这里用 ObjectMapper 读原始 JsonNode。</li>
     * </ul>
     *
     * @param target 待持久化实体（add 为入参实体；update 为入参实体，草稿 needsConfig 回写后随 updateById 落库）
     */
    private void validateSmsSpecOnSave(String bizType, String channelType, Integer enabled,
                                       Integer specVersion, String renderSpecJson,
                                       NotificationTemplate target) {
        if (!"sms".equals(channelType)) {
            return;
        }
        boolean specV2 = specVersion != null && specVersion == 2;
        boolean hasSpecJson = StringUtils.hasText(renderSpecJson);
        if (!specV2 && !hasSpecJson) {
            return;
        }

        boolean draft = enabled != null && enabled == 0;

        // 1) 供应商模板号：启用行 fail-closed（含非法 JSON/空号）；有号清零待配置；草稿空号置待配置
        SmsTemplateSpec spec = SmsTemplateSpec.from(renderSpecJson);
        if (spec.hasTemplateCode()) {
            // 模板号一旦配置，待配置标志必须清零；否则草稿转正后永久拦截发送
            if (target != null) {
                target.setNeedsConfig(0);
            }
        } else if (draft) {
            if (target != null && target.getNeedsConfig() == null) {
                target.setNeedsConfig(1);
            }
        } else {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "短信供应商模板号未配置：请先在阿里云审核通过后填写 SMS_xxx，或先停用/存为待配置草稿");
        }

        // 2) vars 逐行校验（renderSpecJson 空白时无需解析）
        if (!hasSpecJson) {
            return;
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(renderSpecJson);
        } catch (Exception e) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "短信模板渲染参数 JSON 不合法");
        }
        if (root == null || !root.has("vars") || root.get("vars").isNull()) {
            return;
        }
        JsonNode vars = root.get("vars");
        if (!vars.isArray()) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "短信模板变量 vars 必须是数组");
        }

        Set<String> allowedSources = BizVariableRegistry.keys(bizType);
        Set<String> seenProviders = new HashSet<>();
        Set<String> seenSources = new HashSet<>();
        int row = 0;
        for (JsonNode item : vars) {
            row++;
            if (item == null || !item.isObject()) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                        "短信模板变量第 " + row + " 行必须是对象");
            }
            String provider = textOf(item.get("provider")).trim();
            String source = textOf(item.get("source")).trim();
            if (provider.isEmpty()) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                        "短信模板变量第 " + row + " 行供应商变量名(provider)不能为空");
            }
            if (source.isEmpty()) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                        "短信模板变量第 " + row + " 行变量来源(source)不能为空");
            }
            if (!allowedSources.contains(source)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                        "短信模板变量第 " + row + " 行变量来源[" + source + "]不在业务类型[" + bizType
                                + "]允许的变量白名单内");
            }
            if (!seenProviders.add(provider)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                        "短信模板变量第 " + row + " 行供应商变量名[" + provider + "]重复");
            }
            if (!seenSources.add(source)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                        "短信模板变量第 " + row + " 行变量来源[" + source + "]重复");
            }
        }
    }

    private static String textOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        return node.asText();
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
