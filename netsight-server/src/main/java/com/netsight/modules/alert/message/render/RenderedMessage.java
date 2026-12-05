package com.netsight.modules.alert.message.render;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 渲染产物：上下文 + 模板行 → 通道无关的可读内容 + 通道私有下发参数快照。
 */
@Data
@Builder
public class RenderedMessage {

    /** 通道类型：sms / wechat / pushplus */
    private String channelType;

    /** 渲染后标题（日志/PushPlus 标题） */
    private String title;

    /** 渲染后可读正文（日志备份/预览） */
    private String content;

    /** 供应商模板号（阿里云短信） */
    private String providerTemplateCode;

    /** 公众号模板 ID（微信） */
    private String templateId;

    /** 实际下发参数快照（随通道类型解释） */
    private Map<String, Object> payload;

    /** 渲染时缺失的规范变量名 */
    private List<String> missingVars;
}
