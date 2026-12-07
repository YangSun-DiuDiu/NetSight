package com.netsight.modules.alert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 消息变量字典（message_variable）。
 * scene_code 取值：'*' 公共变量 / 变量组名 / 场景编码；本表不设逻辑删除列。
 */
@Data
@TableName("message_variable")
public class MessageVariable {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** '*' / 变量组 / 场景编码 */
    private String sceneCode;

    /** 规范变量名（snake_case） */
    private String varName;

    /** string/int/datetime/enum */
    private String varType;

    /** 1必填 */
    private Integer required;

    /** 示例值 */
    private String example;

    /** 说明 */
    private String description;

    /** 排序 */
    private Integer sortNo;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    /** 非持久化：变量来源标记（registry=短信注册表派生；dict=字典库），仅用于前端展示区分。 */
    @TableField(exist = false)
    private String sourceOf;
}
