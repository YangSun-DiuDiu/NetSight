package com.netsight.modules.inspection.service;

import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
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
import java.util.List;

/**
 * 点检任务通知服务。把"任务生成"动作翻译成统一消息场景上下文 + 联系人 + 派发。
 * 与点检事务解耦：本类不写库，只组装变量、构造联系人、调用统一派发服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InspectionNotifier {

    private final MessageDispatchService dispatchService;
    private final SysTenantMapper tenantMapper;
    private final NotificationContactService contactService;
    private final SysUserMapper userMapper;

    /**
     * 任务生成后通知执行人。场景 tpl_inspection_dispatch，变量统一 snake_case；
     * 通知失败不回滚任务。
     * <p>不设 jumpUrl：task_url 作为业务变量随模板渲染，跳转口径由模板/通道 config 决定。
     */
    public void notifyTaskGenerated(InspectionTask task, String planName, int deviceCount, LocalDate planDate) {
        try {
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

            String planDateStr = planDate == null ? "" : planDate.toString();
            MessageContext ctx = MessageContext.builder("tpl_inspection_dispatch", task.getTenantId(), task.getTaskNo())
                    .title("点检任务提醒")
                    .severity("info")
                    .put("plan_name", planName)
                    .put("task_no", task.getTaskNo())
                    .put("assignee_name", task.getAssigneeName())
                    .put("device_count", String.valueOf(deviceCount))
                    .put("plan_date", planDateStr)
                    .put("status_text", "待执行")
                    .put("task_url", "/m/inspection/" + task.getId())
                    .put("tenant_name", resolveTenantName(task.getTenantId()))
                    .build();

            List<NotificationLog> logs = dispatchService.dispatchByScene(ctx, contacts);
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
