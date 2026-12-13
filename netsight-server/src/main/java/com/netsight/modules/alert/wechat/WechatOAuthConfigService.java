package com.netsight.modules.alert.wechat;

import com.netsight.modules.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 微信网页授权配置（sys_config 持久化，secret 加密存储）。
 * <p><b>边界</b>：这里的 appid/secret 只用于 OAuth 换 openid，不参与任何消息推送；
 * 推送所需的模板、签名、渠道凭证全部在外部消息平台。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WechatOAuthConfigService {

    public static final String KEY_APP_ID = "wechat.oauth.app_id";
    public static final String KEY_APP_SECRET = "wechat.oauth.app_secret";
    public static final String KEY_PUBLIC_BASE_URL = "wechat.oauth.public_base_url";

    private final SysConfigService sysConfigService;

    public String appId() {
        return sysConfigService.getText(KEY_APP_ID);
    }

    public String appSecret() {
        return sysConfigService.getText(KEY_APP_SECRET);
    }

    public String publicBaseUrl() {
        return sysConfigService.getText(KEY_PUBLIC_BASE_URL);
    }

    public boolean isConfigured() {
        return StringUtils.hasText(appId()) && StringUtils.hasText(appSecret());
    }

    /** 管理端展示：secret 只回显掩码，绝不返回明文。 */
    public Map<String, Object> maskedView() {
        String appId = appId();
        String secret = appSecret();
        String baseUrl = publicBaseUrl();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("appId", appId);
        view.put("appSecretMasked", sysConfigService.maskValue(secret));
        view.put("appSecretConfigured", StringUtils.hasText(secret));
        view.put("publicBaseUrl", baseUrl);
        view.put("configured", StringUtils.hasText(appId) && StringUtils.hasText(secret));
        return view;
    }

    /**
     * 保存：secret 传空表示"保持不变"，避免前端回显掩码后误覆盖。
     */
    public void save(String appId, String appSecret, String publicBaseUrl) {
        sysConfigService.save(KEY_APP_ID, appId, false, "微信公众号 AppID，仅用于网页授权换 openid");
        if (StringUtils.hasText(appSecret)) {
            sysConfigService.save(KEY_APP_SECRET, appSecret, true,
                    "微信公众号 AppSecret，加密存储，仅用于网页授权，不用于推送");
        }
        sysConfigService.save(KEY_PUBLIC_BASE_URL, publicBaseUrl, false,
                "微信授权回调外部基址，如 https://api.netsightplus.cn/prod-api");
        log.info("微信授权配置已更新 appId={}", StringUtils.hasText(appId) ? appId : "(空)");
    }
}
