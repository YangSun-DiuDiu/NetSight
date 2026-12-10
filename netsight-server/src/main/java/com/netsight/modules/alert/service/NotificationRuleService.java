package com.netsight.modules.alert.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationRuleMapper;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.BizTypeRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

/**
 * 通知路由规则服务（自动发送策略）
 * 管理员按业务类型配置：事件类型 → 接收人策略 → 绑定消息模板
 * 事件中心按 event_type 匹配启用的规则完成路由
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationRuleService {

    private final NotificationRuleMapper ruleMapper;
    private final NotificationTemplateMapper templateMapper;
    private final ObjectMapper objectMapper;

    /**
     * 分页查询规则（租户隔离）
     */
    public PageResult<NotificationRule> pageRule(long pageNum, long pageSize, String ruleName, String eventType, Integer enabled, Long tenantId) {
        Page<NotificationRule> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<NotificationRule> wrapper = new LambdaQueryWrapper<NotificationRule>()
                .like(StringUtils.hasText(ruleName), NotificationRule::getRuleName, ruleName)
                .eq(StringUtils.hasText(eventType), NotificationRule::getEventType, eventType)
                .eq(enabled != null, NotificationRule::getEnabled, enabled);
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(NotificationRule::getTenantId, SecurityUtils.getTenantId());
        } else if (tenantId != null) {
            wrapper.eq(NotificationRule::getTenantId, tenantId);
        }
        wrapper.orderByDesc(NotificationRule::getId);
        Page<NotificationRule> result = ruleMapper.selectPage(page, wrapper);
        return PageResult.of(result.getTotal(), result.getRecords());
    }

    /**
     * 新增规则（默认归当前租户）
     */
    public void addRule(NotificationRule rule) {
        if (SecurityUtils.isSuperAdmin()) {
            if (rule.getTenantId() == null) {
                rule.setTenantId(SecurityUtils.getTenantId());
            }
        } else {
            rule.setTenantId(SecurityUtils.getTenantId());
        }
        validateEventType(rule.getEventType());
        validateTemplateBinding(rule.getTenantId(), rule.getTemplateId());
        validateDuplicateEnabled(rule.getTenantId(), rule.getEventType(), null);
        if (rule.getEnabled() == null) {
            rule.setEnabled(1);
        }
        ruleMapper.insert(rule);
    }

    /**
     * 修改规则（仅本租户；禁止篡改租户归属，防跨租户覆盖）
     */
    public void updateRule(NotificationRule rule) {
        NotificationRule exist = ruleMapper.selectById(rule.getId());
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "规则不存在");
        }
        checkTenantPermission(exist.getTenantId());
        validateEventType(rule.getEventType());
        validateTemplateBinding(exist.getTenantId(), rule.getTemplateId());
        validateDuplicateEnabled(exist.getTenantId(), rule.getEventType(), rule.getId());
        // 【加固】强制租户一致：updateById 时即使请求体带 tenantId 也不允许改归属
        rule.setTenantId(exist.getTenantId());
        ruleMapper.updateById(rule);
    }

    /**
     * 删除规则（仅本租户）
     */
    public void deleteRule(Long id) {
        NotificationRule exist = ruleMapper.selectById(id);
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "规则不存在");
        }
        checkTenantPermission(exist.getTenantId());
        ruleMapper.deleteById(id);
    }

    /**
     * 查询租户下启用的规则列表（事件中心匹配用，按规则ID倒序，命中最新配置）
     */
    public List<NotificationRule> listEnabledRules(Long tenantId) {
        return ruleMapper.selectList(new LambdaQueryWrapper<NotificationRule>()
                .eq(NotificationRule::getEnabled, 1)
                .eq(NotificationRule::getTenantId, tenantId)
                .orderByDesc(NotificationRule::getId));
    }

    /**
     * 解析接收人策略 JSON → 通知联系人 ID 列表（新格式 {"type":"fixed","contactIds":[1,2]}）
     * 发送时按 contactIds 查联系人，再按通道分别解析 mobile/openid。
     */
    public List<Long> parseContactIds(NotificationRule rule) {
        if (!StringUtils.hasText(rule.getReceiverStrategyJson())) {
            return List.of();
        }
        try {
            Map<String, Object> strategy = objectMapper.readValue(rule.getReceiverStrategyJson(),
                    new TypeReference<>() {
                    });
            Object ids = strategy.get("contactIds");
            if (ids instanceof List<?> list) {
                List<Long> result = new java.util.ArrayList<>();
                for (Object o : list) {
                    if (o instanceof Number n) {
                        result.add(n.longValue());
                    } else {
                        try {
                            result.add(Long.valueOf(String.valueOf(o)));
                        } catch (Exception ignored) {
                        }
                    }
                }
                return result;
            }
            return List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    /** v6 仅允许设备离线事件规则。 */
    private void validateEventType(String eventType) {
        if (!BizTypeRegistry.DEVICE_OFFLINE.equals(eventType)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "当前仅支持设备离线通知规则");
        }
    }

    /** 规则必须绑定本租户、启用、已绑渠道实例的 device_offline 模板。 */
    private void validateTemplateBinding(Long tenantId, Long templateId) {
        if (templateId == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "请选择绑定的消息模板");
        }
        if (tenantId == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "无法确定规则所属租户");
        }
        // R12：selectByIdIgnoreTenant 为两参 (id, tenantId)，SQL 显式带租户等值；调用方仍校验返回行
        NotificationTemplate tpl = templateMapper.selectByIdIgnoreTenant(templateId, tenantId);
        if (tpl == null || !tenantId.equals(tpl.getTenantId())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "绑定的模板不存在或不属于当前租户");
        }
        if (!BizTypeRegistry.DEVICE_OFFLINE.equals(tpl.getTemplateCode())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "规则只能绑定设备离线通知模板");
        }
        if (tpl.getEnabled() == null || tpl.getEnabled() != 1) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "绑定的模板已停用，请启用后再保存规则");
        }
        if (tpl.getChannelId() == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "绑定的模板未配置渠道实例");
        }
    }

    /**
     * 重复启用校验：同租户同事件类型不允许存在另一条启用规则；update 时排除自身。
     */
    private void validateDuplicateEnabled(Long tenantId, String eventType, Long excludeId) {
        LambdaQueryWrapper<NotificationRule> wrapper = new LambdaQueryWrapper<NotificationRule>()
                .eq(NotificationRule::getTenantId, tenantId)
                .eq(NotificationRule::getEventType, eventType)
                .eq(NotificationRule::getEnabled, 1);
        if (excludeId != null) {
            wrapper.ne(NotificationRule::getId, excludeId);
        }
        Long count = ruleMapper.selectCount(wrapper);
        if (count != null && count > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "该事件类型已存在启用规则");
        }
    }

    /**
     * 数据隔离校验（targetTenantId 为 null 属脏数据，一并拦截防 NPE/越权）
     */
    private void checkTenantPermission(Long targetTenantId) {
        if (!SecurityUtils.isSuperAdmin()
                && (targetTenantId == null || !targetTenantId.equals(SecurityUtils.getTenantId()))) {
            throw new ServiceException(ResultCode.FORBIDDEN);
        }
    }
}
