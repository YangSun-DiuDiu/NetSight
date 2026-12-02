package com.netsight.modules.workflow.service;

import com.netsight.common.exception.ServiceException;
import com.netsight.modules.workflow.event.WorkflowApprovalEvent;
import org.dromara.warm.flow.core.service.DefService;
import org.dromara.warm.flow.core.service.InsService;
import org.dromara.warm.flow.core.service.TaskService;
import org.dromara.warm.flow.core.service.UserService;
import org.dromara.warm.flow.orm.entity.FlowDefinition;
import org.dromara.warm.flow.orm.mapper.FlowUserMapper;
import org.dromara.warm.flow.core.entity.Definition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkflowServiceTenantFlowTest {

    @Mock private DefService defService;
    @Mock private InsService insService;
    @Mock private TaskService taskService;
    @Mock private UserService flowUserService;
    @Mock private FlowUserMapper flowUserMapper;
    @Mock private com.netsight.modules.workflow.mapper.ApprovalBillMapper approvalBillMapper;
    @Mock private JdbcTemplate jdbcTemplate;
    @Mock private ApplicationEventPublisher eventPublisher;

    private WorkflowService service;

    @BeforeEach
    void setUp() {
        service = new WorkflowService(defService, insService, taskService, flowUserService, flowUserMapper,
                approvalBillMapper, jdbcTemplate, eventPublisher);
    }

    @Test
    void rejectsPublishedFlowWhenTenantHasNoDefinition() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(0);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.getPublishedByFlowCode("inspection_task_confirm", 17L));

        assertTrue(ex.getMessage().contains("租户17"));
        verify(defService, never()).getPublishByFlowCode(anyString());
    }

    @Test
    void returnsPublishedFlowWhenTenantDefinitionExists() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(1);
        FlowDefinition definition = new FlowDefinition();
        definition.setFlowCode("inspection_task_confirm");
        definition.setFlowName("点检任务确认");
        definition.setTenantId("17");
        when(defService.getOne(any(FlowDefinition.class))).thenReturn(definition);

        Definition result = service.getPublishedByFlowCode("inspection_task_confirm", 17L);

        assertEquals("点检任务确认", result.getFlowName());
        ArgumentCaptor<FlowDefinition> captor = ArgumentCaptor.forClass(FlowDefinition.class);
        verify(defService).getOne(captor.capture());
        assertEquals("17", captor.getValue().getTenantId());
        assertEquals("inspection_task_confirm", captor.getValue().getFlowCode());
        verify(defService, never()).getPublishByFlowCode(anyString());
    }

    @Test
    void doesNotLeakOtherTenantDefinitionWhenScopedLookupEmpty() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(1);
        when(defService.getOne(any(FlowDefinition.class))).thenReturn(null);

        assertThrows(ServiceException.class,
                () -> service.getPublishedByFlowCode("spare_out_stock", 34L));
        verify(defService, never()).getPublishByFlowCode(anyString());
    }

    @Test
    void hasPublishedFlowIsTenantScoped() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(0);

        assertFalse(service.hasPublishedFlow("inspection_task_confirm", 17L));
        verify(defService, never()).getPublishByFlowCode(anyString());
    }

    @Test
    void hasPublishedFlowUsesTenantCountNotEngineLookup() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(1);

        assertTrue(service.hasPublishedFlow("work_order_accept", 34L));
        verify(defService, never()).getPublishByFlowCode(anyString());
    }

    @Test
    void sourceTemplateListReturnsCamelCaseKeys() {
        java.util.Map<String, Object> row = new java.util.HashMap<>();
        row.put("id", 100000L);
        row.put("flow_code", "spare_out_stock");
        row.put("flow_name", "备件出库审批");
        row.put("category", "spare");
        row.put("version", "1");
        // tinyint(1) 经 JDBC 可能映射为 Boolean，需归一为数值 1/0
        row.put("is_publish", Boolean.TRUE);
        row.put("create_time", "2026-10-13 19:02:48");
        when(jdbcTemplate.queryForList(anyString(), any(Object[].class))).thenReturn(java.util.List.of(row));

        java.util.List<java.util.Map<String, Object>> result = service.listSourceTemplates();

        assertEquals(1, result.size());
        java.util.Map<String, Object> item = result.get(0);
        assertEquals("spare_out_stock", item.get("flowCode"));
        assertEquals("备件出库审批", item.get("flowName"));
        assertEquals(Integer.valueOf(1), item.get("isPublish"));
        assertTrue(item.containsKey("createTime"));
        assertFalse(item.containsKey("flow_code"));
    }

    @Test
    void skipsEmptySkeletonSourceWithoutInsertingDefinition() {
        java.util.Map<String, Object> def = new java.util.HashMap<>();
        def.put("id", 2110639375763107842L);
        def.put("flow_code", "spare_out_stock");
        def.put("flow_name", "备件出库审批");
        def.put("node_cnt", 0);
        when(jdbcTemplate.queryForList(anyString(), any(Object[].class)))
                .thenReturn(java.util.List.of(def));
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(0);

        int copied = service.copyFlowTemplatesSelectively(34L, java.util.List.of("spare_out_stock"), "skip");

        assertEquals(0, copied);
        verify(jdbcTemplate, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void fiveArgEventConstructorStillWorks() {
        WorkflowApprovalEvent event = new WorkflowApprovalEvent(
                "out_stock", "OUT001", true, "ok", "approved");

        assertEquals("out_stock", event.getBizType());
        assertEquals(null, event.getBillId());
        assertEquals(null, event.getTenantId());
    }
}
