package com.netsight.modules.alert.wechat;

import com.netsight.common.core.R;
import com.netsight.framework.aspectj.Log;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 系统设置 → 微信授权配置（仅超管）。
 * <p>只维护网页授权所需的 appid/secret/回调基址；推送凭证不在这里，也不在 NetSight。
 */
@RestController
@RequestMapping("/system/wechat-oauth")
@RequiredArgsConstructor
public class WechatOAuthConfigController {

    private final WechatOAuthConfigService configService;

    @PreAuthorize("hasRole('super_admin') or hasAuthority('system:wechat-oauth:view')")
    @GetMapping
    public R<Map<String, Object>> get() {
        return R.ok(configService.maskedView());
    }

    @PreAuthorize("hasRole('super_admin') or hasAuthority('system:wechat-oauth:edit')")
    @PutMapping
    @Log(module = "微信授权配置", action = "保存")
    public R<Void> save(@RequestBody WechatOAuthConfigRequest request) {
        configService.save(request.getAppId(), request.getAppSecret(), request.getPublicBaseUrl());
        return R.ok();
    }
}
