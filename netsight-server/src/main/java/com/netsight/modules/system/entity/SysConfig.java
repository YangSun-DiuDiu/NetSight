package com.netsight.modules.system.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.netsight.common.core.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 系统级键值配置（全局，不参与租户过滤）。
 * <p>目前承载微信网页授权凭据；推送类凭证一律在外部消息平台，不落本表。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_config")
public class SysConfig extends BaseEntity {

    private String configKey;

    /** 配置值；{@code enc:} 前缀为 AES-GCM 密文 */
    private String configValue;

    /** 是否加密存储：1是/0否 */
    private Integer encrypted;

    private String remark;
}
