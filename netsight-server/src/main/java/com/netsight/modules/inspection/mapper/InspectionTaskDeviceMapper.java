package com.netsight.modules.inspection.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.netsight.modules.inspection.entity.InspectionTaskDevice;
import org.apache.ibatis.annotations.Mapper;

/**
 * 点检任务-设备关联 Mapper
 */
@Mapper
public interface InspectionTaskDeviceMapper extends BaseMapper<InspectionTaskDevice> {
}
