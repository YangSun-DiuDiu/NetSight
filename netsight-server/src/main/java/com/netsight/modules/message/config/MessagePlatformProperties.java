package com.netsight.modules.message.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 外部消息平台接入配置。
 * <p>平台为单租户、无凭证调用，鉴权仅靠 IP 白名单；因此这里没有 api-key。
 */
@Data
@Component
@ConfigurationProperties(prefix = "netsight.message-platform")
public class MessagePlatformProperties {

    /** 总开关；false 时所有发送直接落失败日志，不发 HTTP。 */
    private boolean enabled = true;

    /** 平台根地址，如 http://10.200.0.4:8091 。 */
    private String baseUrl = "";

    /** 发送路径。 */
    private String sendPath = "/api/v1/messages";

    /** 连接超时（ms）。 */
    private int connectTimeoutMs = 1000;

    /** 业务链路读超时（ms）：平台同步等渠道返回，实测 0.4~0.9s，最长 5s。 */
    private int readTimeoutMs = 8000;

    /** 登录验证码读超时（ms）：用户在前台等待，必须更短。 */
    private int loginReadTimeoutMs = 5000;

    /** 业务链路最大尝试次数（含首次）。 */
    private int maxAttempts = 3;

    /** 重试间隔（ms，逗号分隔）。 */
    private String retryIntervals = "200,1000,3000";

    /** 本地联调 MOCK：不发起真实 HTTP。 */
    private boolean mock = false;

    /** 场景目录 classpath 位置。 */
    private String sceneCatalog = "classpath:message-platform-scene-catalog.yml";

    /** 业务类型 → 平台场景码；空值表示该业务暂不发送。 */
    private Map<String, String> defaultScenes = new LinkedHashMap<>();

    /** 回调签名密钥（平台 mc.callback.signing-secret）；为空表示不启用回调。 */
    private String callbackSigningSecret = "";

    /** 回调地址（https，平台要求）；为空则发送时不带 callbackUrl。 */
    private String callbackUrl = "";
}
