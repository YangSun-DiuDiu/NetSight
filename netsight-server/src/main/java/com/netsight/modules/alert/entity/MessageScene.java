package com.netsight.modules.alert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 消息场景注册表（message_scene）。
 * 场景编码沿用模板编码 tpl_xxx；本表不设逻辑删除列。
 */
@Data
@TableName("message_scene")
public class MessageScene {

    /** 场景编码（主键） */
    @TableId(type = IdType.INPUT)
    private String sceneCode;

    /** 场景名称 */
    private String sceneName;

    /** 变量组：device/order/inspection/stock/auth/manual */
    private String varGroup;

    /** 所属模块 */
    private String module;

    /** 默认标题模板 */
    private String titleTemplate;

    /** 默认跳转地址模板 */
    private String jumpUrlTemplate;

    /** 1启用 0停用 */
    private Integer enabled;

    /** 说明 */
    private String remark;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
