-- ============================================================================
-- 侧边栏顶级菜单改名：告警中心 -> 通知中心
-- 日期：2026-12-05
--
-- 背景：菜单展示名来自 sys_permission.perm_name（/getRouters 的 meta.title），
--       侧边栏、面包屑、页签标题均由该字段渲染，改这里即可全站生效。
-- 范围：仅改展示名；perm_key(alert:menu)、path(/alert)、component、icon、
--       子菜单与按钮权限一律不动，路由与权限判定不受影响。
-- 幂等：按 perm_key 精确定位，重复执行无副作用。
-- ============================================================================

UPDATE sys_permission
   SET perm_name  = '通知中心',
       update_time = NOW()
 WHERE perm_key  = 'alert:menu'
   AND del_flag  = 0
   AND perm_name <> '通知中心';
