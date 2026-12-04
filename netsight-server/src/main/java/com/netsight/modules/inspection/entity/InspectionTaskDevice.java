package com.netsight.modules.inspection.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.netsight.common.core.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 点检任务-设备关联表（一计划一轮一条主任务，内挂全部设备）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("inspection_task_device")
public class InspectionTaskDevice extends BaseEntity {

    /** 所属租户ID */
    private Long tenantId;

    /** 点检任务ID */
    private Long taskId;

    /** 设备ID */
    private Long deviceId;

    /** 设备编码快照 */
    private String deviceCode;

    /** 设备名称快照 */
    private String deviceName;

    /** 设备类型快照 */
    private String deviceType;

    /** 设备IP快照 */
    private String deviceIp;

    /** 位置快照 */
    private String location;

    /** 设备结果：0 未检 / 1 正常 / 2 异常 */
    private Integer inspectStatus;

    /** 异常点检项名称汇总（展示用，快照） */
    private String abnormalItems;
}
