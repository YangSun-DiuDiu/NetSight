package com.netsight.modules.alert.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.netsight.modules.alert.entity.NotificationTemplate;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface NotificationTemplateMapper extends BaseMapper<NotificationTemplate> {

    /**
     * 按业务类型取该租户绑定通道实例的唯一启用模板行（1:1:1）。
     * <p>异步线程无登录态，显式按 tenant_id 过滤并绕过多租户拦截器；1:1:1 收口后一个业务类型一个租户至多一条启用行。
     *
     * @param tenantId 租户ID
     * @param bizType  业务类型编码（template_code，device_offline/order_dispatch/login_code）
     * @return 绑定了通道实例且启用、未删除的模板行；无匹配返回 null
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{bizType} AND channel_id IS NOT NULL " +
            "AND enabled = 1 AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectBoundTemplate(@Param("tenantId") Long tenantId,
                                             @Param("bizType") String bizType);

    /**
     * 按主键查模板（异步线程/跨租户校验用）：绕过多租户拦截器（异步线程无登录态），
     * 但 SQL 显式带 tenantId 条件做租户隔离；调用方仍须校验返回行 tenantId 作为纵深防御。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE id = #{id} AND tenant_id = #{tenantId} AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectByIdIgnoreTenant(@Param("id") Long id, @Param("tenantId") Long tenantId);

    /**
     * 取租户覆盖行（绑定具体通道实例）。异步线程无登录态，显式按租户过滤并绕过多租户拦截器。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{bizType} AND channel_type = #{channelType} " +
            "AND channel_id = #{channelId} AND enabled = 1 AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectOverrideByChannelId(@Param("tenantId") Long tenantId,
                                                   @Param("bizType") String bizType,
                                                   @Param("channelType") String channelType,
                                                   @Param("channelId") Long channelId);

    /**
     * 取租户默认覆盖行（channel_id 为空，按通道类型兜底）。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{bizType} AND channel_type = #{channelType} " +
            "AND channel_id IS NULL AND enabled = 1 AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectOverrideDefault(@Param("tenantId") Long tenantId,
                                               @Param("bizType") String bizType,
                                               @Param("channelType") String channelType);

    /**
     * 取平台基线行（tenant_id=0，不绑定实例，仅作文案/布局兜底）。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = 0 " +
            "AND template_code = #{bizType} AND channel_type = #{channelType} " +
            "AND enabled = 1 AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectBaseline(@Param("bizType") String bizType,
                                        @Param("channelType") String channelType);

    /**
     * V1.1.10：复制租户1（默认租户）完整模板集到新租户，一条 SQL 原子完成。
     * <p>@InterceptorIgnore(tenantLine=true)：绕过多租户拦截器——复制源为租户1 公共模板，
     * INSERT 目标租户为新租户（非当前登录租户），均不能被当前租户上下文拦截过滤。
     * 返回复制条数。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Insert("INSERT INTO notification_template" +
            " (tenant_id, template_code, template_name, channel_type, content, enabled, del_flag, create_time, update_time)" +
            " SELECT #{newTenantId}, template_code, template_name, channel_type, content, enabled, 0, NOW(), NOW()" +
            " FROM notification_template WHERE tenant_id = 1 AND del_flag = 0")
    int copyTemplatesFromDefault(@Param("newTenantId") Long newTenantId);
}
