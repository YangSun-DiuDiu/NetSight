package com.netsight.modules.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.netsight.modules.system.entity.SysConfig;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统配置 Mapper（sys_config 已在租户拦截白名单中）。
 */
@Mapper
public interface SysConfigMapper extends BaseMapper<SysConfig> {
}
