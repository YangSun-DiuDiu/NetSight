package com.netsight.modules.alert.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.netsight.modules.alert.entity.NotificationTemplate;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface NotificationTemplateMapper extends BaseMapper<NotificationTemplate> {

    /**
     * 按场景取该租户绑定通道实例的唯一启用模板行。
     * <p>异步线程无登录态，显式按 tenant_id 过滤并绕过多租户拦截器；1:1:1 收口后一个场景一个租户至多一条启用行。
     *
     * @param tenantId  租户ID
     * @param sceneCode 场景编码（template_code，tpl_xxx）
     * @return 绑定了通道实例且启用、未删除的模板行；无匹配返回 null
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{sceneCode} AND channel_id IS NOT NULL " +
            "AND enabled = 1 AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectSceneTemplate(@Param("tenantId") Long tenantId,
                                             @Param("sceneCode") String sceneCode);

    /**
     * 取租户覆盖行（绑定具体通道实例）。异步线程无登录态，显式按租户过滤并绕过多租户拦截器。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{sceneCode} AND channel_type = #{channelType} " +
            "AND channel_id = #{channelId} AND enabled = 1 AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectOverrideByChannelId(@Param("tenantId") Long tenantId,
                                                   @Param("sceneCode") String sceneCode,
                                                   @Param("channelType") String channelType,
                                                   @Param("channelId") Long channelId);

    /**
     * 取租户默认覆盖行（channel_id 为空，按通道类型兜底）。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{sceneCode} AND channel_type = #{channelType} " +
            "AND channel_id IS NULL AND enabled = 1 AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectOverrideDefault(@Param("tenantId") Long tenantId,
                                               @Param("sceneCode") String sceneCode,
                                               @Param("channelType") String channelType);

    /**
     * 取平台基线行（tenant_id=0，不绑定实例，仅作文案/布局兜底）。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = 0 " +
            "AND template_code = #{sceneCode} AND channel_type = #{channelType} " +
            "AND enabled = 1 AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectBaseline(@Param("sceneCode") String sceneCode,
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

    /**
     * 按场景 + 渠道类型定位唯一启用模板行（规则链路 / 直派兜底）。
     * 同 (tenant,template_code,channel_type) 启用行由应用层唯一性保证唯一；ORDER BY id 兜底。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{sceneCode} AND channel_type = #{channelType} " +
            "AND channel_id IS NOT NULL AND enabled = 1 AND del_flag = 0 ORDER BY id ASC LIMIT 1")
    NotificationTemplate selectBySceneAndChannel(@Param("tenantId") Long tenantId,
                                                @Param("sceneCode") String sceneCode,
                                                @Param("channelType") String channelType);

    /** 列出租户某场景下全部启用且绑定实例的模板行（业务类型字典接口 / 直派选行用）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{sceneCode} AND channel_id IS NOT NULL " +
            "AND enabled = 1 AND del_flag = 0 ORDER BY id ASC")
    List<NotificationTemplate> selectEnabledByScene(@Param("tenantId") Long tenantId,
                                                    @Param("sceneCode") String sceneCode);

    /**
     * 统计同场景同渠道类型下已绑定通道实例的启用模板行数（应用层唯一性校验，排除自身）。
     * 统计口径与 selectSceneTemplate/selectBySceneAndChannel 一致：channel_id IS NOT NULL。
     * excludeId 新增传 0，编辑传当前模板自身 id；为 null 时按 0 处理，避免 id &lt;&gt; NULL 恒为 UNKNOWN。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(1) FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{templateCode} AND channel_type = #{channelType} " +
            "AND channel_id IS NOT NULL AND enabled = 1 AND del_flag = 0 " +
            "AND id <> IFNULL(#{excludeId}, 0)")
    long countEnabledSameSceneType(@Param("tenantId") Long tenantId,
                                   @Param("templateCode") String templateCode,
                                   @Param("channelType") String channelType,
                                   @Param("excludeId") Long excludeId);
}
