package com.netsight.modules.inspection.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.service.NotificationChannelService;
import com.netsight.modules.alert.service.NotificationContactService;
import com.netsight.modules.inspection.entity.InspectionTask;
import com.netsight.modules.system.entity.SysTenant;
import com.netsight.modules.system.entity.SysUser;
import com.netsight.modules.system.mapper.SysTenantMapper;
import com.netsight.modules.system.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 点检任务通知服务。把"任务生成"动作翻译成通知域 EventRecord + 模板 + 通道发送。
 * 与点检事务解耦：本类不写库，只组装变量、构造联系人、调用通道中心 dispatch。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InspectionNotifier {

    private final NotificationTemplateMapper templateMapper;
    private final NotificationChannelService channelService;
    private final SysTenantMapper tenantMapper;
    private final NotificationContactService contactService;
    private final SysUserMapper userMapper;

    /**
     * 任务生成后通知执行人。模板即通道：按 tpl_inspection_dispatch 编码拉同租户全部启用模板，
     * 由通道中心按通道（微信/短信/PushPlus）逐条展开发送；通知失败不回滚任务。
     */
    public void notifyTaskGenerated(InspectionTask task, String planName, int deviceCount, LocalDate planDate) {
        try {
            NotificationTemplate mainTemplate = templateMapper.selectOne(
                    new LambdaQueryWrapper<NotificationTemplate>()
                            .eq(NotificationTemplate::getTemplateCode, "tpl_inspection_dispatch")
                            .eq(NotificationTemplate::getTenantId, task.getTenantId())
                            .eq(NotificationTemplate::getEnabled, 1)
                            .last("LIMIT 1"));
            if (mainTemplate == null) {
                log.warn("点检通知模板 tpl_inspection_dispatch 不存在，跳过通知 tenantId={}", task.getTenantId());
                return;
            }

            // 执行人是系统用户：取手机号匹配联系人；未命中则构造仅含手机号的临时联系人（短信兜底）
            SysUser assignee = userMapper.selectById(task.getAssigneeId());
            String phone = assignee == null ? null : assignee.getPhone();
            if (!StringUtils.hasText(phone)) {
                log.warn("点检执行人[{}]未配置手机号，任务[{}]通知跳过", task.getAssigneeName(), task.getTaskNo());
                return;
            }
            List<NotificationContact> contacts = new ArrayList<>();
            NotificationContact matched = contactService
                    .listByTenantAndPhone(task.getTenantId(), phone).stream()
                    .filter(c -> c.getStatus() != null && c.getStatus() == 1)
                    .findFirst().orElse(null);
            if (matched != null) {
                contacts.add(matched);
            } else {
                NotificationContact c = new NotificationContact();
                c.setName(task.getAssigneeName());
                c.setMobile(phone);
                contacts.add(c);
            }

            NotificationRule rule = new NotificationRule();
            rule.setTemplateId(mainTemplate.getId());

            EventRecord event = new EventRecord();
            event.setTenantId(task.getTenantId());
            event.setEventType("inspection_dispatch");
            event.setEventSource("inspection");
            event.setSeverity("info");
            event.setBizId(task.getTaskNo());
            event.setDeviceName(planName);
            event.setContent("点检任务提醒");
            event.setStatus("pending");
            event.setRetryCount(0);

            String planDateStr = planDate == null ? "" : planDate.toString();
            Map<String, Object> vars = new HashMap<>();
            vars.put("planName", planName);
            vars.put("plan_name", planName);
            vars.put("taskNo", task.getTaskNo());
            vars.put("task_no", task.getTaskNo());
            vars.put("assigneeName", task.getAssigneeName());
            vars.put("assignee_name", task.getAssigneeName());
            vars.put("deviceCount", deviceCount);
            vars.put("device_count", deviceCount);
            vars.put("planDate", planDateStr);
            vars.put("plan_date", planDateStr);
            vars.put("status_text", "待执行");
            vars.put("tenantName", resolveTenantName(task.getTenantId()));
            vars.put("tenant_name", resolveTenantName(task.getTenantId()));
            vars.put("task_url", "/m/inspection/" + task.getId());

            List<NotificationLog> logs = channelService.dispatch(event, rule, contacts, null, vars, null);
            log.info("点检任务[{}]通知已发送，日志{}条", task.getTaskNo(), logs.size());
        } catch (Exception e) {
            log.error("点检任务[{}]通知异常: {}", task.getTaskNo(), e.getMessage(), e);
        }
    }

    /**
     * 按租户 ID 解析租户名称（查不到/异常兜底空串）。
     */
    private String resolveTenantName(Long tenantId) {
        if (tenantId == null) {
            return "";
        }
        try {
            SysTenant tenant = tenantMapper.selectById(tenantId);
            return tenant == null ? "" : (tenant.getTenantName() == null ? "" : tenant.getTenantName());
        } catch (Exception e) {
            log.warn("解析租户名称失败 tenantId={}: {}", tenantId, e.getMessage());
            return "";
        }
    }
}
