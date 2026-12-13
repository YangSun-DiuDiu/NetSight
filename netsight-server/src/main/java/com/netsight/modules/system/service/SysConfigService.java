package com.netsight.modules.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.common.util.TokenCrypto;
import com.netsight.modules.system.entity.SysConfig;
import com.netsight.modules.system.mapper.SysConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 系统键值配置读写。
 * <p>约定：{@code encrypted=1} 的键落库前 AES-GCM 加密，读取时解密；接口层永不回显明文。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysConfigService {

    private final SysConfigMapper configMapper;
    private final TokenCrypto tokenCrypto;

    /** 取原始值（已解密）；不存在返回 null。 */
    public String getValue(String key) {
        SysConfig config = findByKey(key);
        if (config == null) {
            return null;
        }
        String value = config.getConfigValue();
        if (config.getEncrypted() != null && config.getEncrypted() == 1) {
            return tokenCrypto.decrypt(value);
        }
        return value;
    }

    /** 取非空值；缺失返回空串。 */
    public String getText(String key) {
        String value = getValue(key);
        return value == null ? "" : value.trim();
    }

    /**
     * 保存配置：空值视为"清空"；加密键自动加密。
     */
    @Transactional(rollbackFor = Exception.class)
    public void save(String key, String value, boolean encrypted, String remark) {
        if (!StringUtils.hasText(key)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "配置键不能为空");
        }
        String stored = StringUtils.hasText(value) ? value.trim() : "";
        if (encrypted && StringUtils.hasText(stored)) {
            stored = tokenCrypto.encrypt(stored);
        }
        SysConfig exist = findByKey(key);
        if (exist == null) {
            SysConfig config = new SysConfig();
            config.setConfigKey(key);
            config.setConfigValue(stored);
            config.setEncrypted(encrypted ? 1 : 0);
            config.setRemark(remark);
            configMapper.insert(config);
            return;
        }
        SysConfig update = new SysConfig();
        update.setId(exist.getId());
        update.setConfigValue(stored);
        update.setEncrypted(encrypted ? 1 : 0);
        if (StringUtils.hasText(remark)) {
            update.setRemark(remark);
        }
        configMapper.updateById(update);
    }

    /** 掩码展示：只露前 4 + 后 4，长度不足 8 位全掩码。 */
    public String maskValue(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        String v = value.trim();
        if (v.length() < 8) {
            return "****";
        }
        return v.substring(0, 4) + "****" + v.substring(v.length() - 4);
    }

    private SysConfig findByKey(String key) {
        if (!StringUtils.hasText(key)) {
            return null;
        }
        return configMapper.selectOne(new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getConfigKey, key)
                .last("LIMIT 1"));
    }
}
