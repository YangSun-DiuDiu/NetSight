package com.netsight.modules.workorder.service;

import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.message.BizTypeRegistry;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
import com.netsight.modules.alert.service.NotificationContactService;
import com.netsight.modules.system.entity.SysTenant;
import com.netsight.modules.system.mapper.SysTenantMapper;
import com.netsight.modules.workorder.entity.Repairer;
import com.netsight.modules.workorder.entity.WorkOrder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 工单派单通知服务。
 * 从 WorkOrderService 抽出，负责把"工单派单"动作翻译成统一消息业务变量上下文 + 联系人 + 派发。
 * 与工单状态机解耦：本类不写库，只负责组装变量、构造联系人、调用统一派发服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkOrderNotifier {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MessageDispatchService dispatchService;
    private final SysTenantMapper tenantMapper;
    private final NotificationContactService contactService;

    /**
     * 派单自动通知：业务类型 order_dispatch，变量统一 snake_case。
     * 由 WorkOrderService.dispatch 人工派单的 afterCommit 回调调用（D7：自动指派不再发通知）——
     * 事务已提交，HTTP 发送失败不回滚工单。
     * <p>异步执行（{@code @Async("eventExecutor")}）：afterCommit 回调虽在 Tomcat 请求线程触发，
     * 但本方法经 Spring 代理提交到 eventExecutor 线程池，"发 HTTP 等平台回执 + 落 notification_log"
     * 不再阻塞派单接口；WorkOrderService 跨 bean 注入本类代理，注解可生效（同类 this 自调用才会绕过代理）。
     * <p>不设 jumpUrl：跳转行为由模板行/通道 config 决定，避免 H5 路径口径漂移。
     */
    @Async("eventExecutor")
    public void notifyRepairer(WorkOrder order, Repairer repairer) {
        try {
            // 构造联系人：优先复用租户下与维修员手机号一致的已登记启用联系人（带 openid/appId），
            // 查不到仍保留手机号走短信，不阻断工单、不自动创建联系人。
            List<NotificationContact> contacts = new ArrayList<>();
            if (StringUtils.hasText(repairer.getPhone())) {
                NotificationContact matched = contactService
                        .listByTenantAndPhone(order.getTenantId(), repairer.getPhone()).stream()
                        .filter(c -> c.getStatus() != null && c.getStatus() == 1)
                        .findFirst().orElse(null);
                if (matched != null) {
                    contacts.add(matched);
                } else {
                    NotificationContact c = new NotificationContact();
                    c.setName(repairer.getName());
                    c.setMobile(repairer.getPhone());
                    contacts.add(c);
                }
            }
            if (contacts.isEmpty()) {
                log.warn("维修人员[{}]未配置手机号，派单通知跳过", repairer.getName());
                return;
            }

            String faultDesc = StringUtils.hasText(order.getDescription())
                    ? normalizeOneLine(order.getDescription())
                    : ("设备" + ("offline".equals(order.getFaultType()) ? "离线" : "链路异常"));

            MessageContext ctx = MessageContext.builder(BizTypeRegistry.ORDER_DISPATCH, order.getTenantId(), order.getOrderNo())
                    .title("工单派单通知")
                    .severity("warning")
                    .put("order_no", order.getOrderNo())
                    .put("repairer_name", repairer.getName())
                    .put("fault_desc", faultDesc)
                    .put("device_name", order.getDeviceName() == null ? "" : order.getDeviceName())
                    .put("device_ip", order.getDeviceIp() == null ? "" : order.getDeviceIp())
                    .put("device_type", order.getDeviceType() == null ? "" : order.getDeviceType())
                    .put("location", order.getDeviceLocation() == null ? "" : order.getDeviceLocation())
                    .put("content", order.getDescription() == null ? "" : order.getDescription())
                    .put("tenant_name", resolveTenantName(order.getTenantId()))
                    .put("time", order.getDispatchTime() != null
                            ? order.getDispatchTime().format(TIME_FMT)
                            : LocalDateTime.now().format(TIME_FMT))
                    .build();

            List<NotificationLog> logs = dispatchService.dispatch(ctx, contacts);
            long failed = logs.stream().filter(l -> l.getSuccess() != null && l.getSuccess() == 0).count();
            if (failed > 0) {
                log.warn("工单[{}]派单通知发送失败，日志{}条，失败{}条", order.getOrderNo(), logs.size(), failed);
            } else {
                log.info("工单[{}]派单通知已提交平台，日志{}条", order.getOrderNo(), logs.size());
            }
        } catch (Exception e) {
            log.error("工单[{}]派单通知异常: {}", order.getOrderNo(), e.getMessage(), e);
        }
    }

    /**
     * 故障描述压成单行：短信模板是连续叙述，工单描述里的换行/连续空白会把正文撑开，
     * 也会浪费计费字数（平台模板 80 字即 2 段）。长度截断交给场景契约 maxLength(35)（阿里云渠道实测单变量上限 35，见 message-platform-scene-catalog.yml）。
     */
    private String normalizeOneLine(String text) {
        return text.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s{2,}", " ").trim();
    }

    /**
     * 按租户 ID 解析租户名称（sys_tenant 为系统表，不受租户拦截；查不到/异常兜底空串）。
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
