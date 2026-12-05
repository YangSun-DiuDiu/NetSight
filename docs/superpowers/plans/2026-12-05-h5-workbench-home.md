# H5 工作台首页 实施计划

- 对应设计：`docs/superpowers/specs/2026-12-05-h5-workbench-home-design.md`
- 分支：`feature/wechat-mp-full-support`
- 代码根：`D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support`

## 任务 1：后端点检列表支持可选排序参数

**文件**

- `netsight-server/src/main/java/com/netsight/modules/inspection/controller/InspectionController.java`
- `netsight-server/src/main/java/com/netsight/modules/inspection/service/InspectionService.java`

**步骤**

1. `InspectionController#taskList` 增加 `@RequestParam(required = false) String sort`，透传给 service。
2. `InspectionService#pageTask` 签名增加 `String sort`；排序分支：
   - `"planDateAsc".equals(sort)` → `.orderByAsc(InspectionTask::getPlanDate).orderByAsc(InspectionTask::getStatus).orderByDesc(InspectionTask::getId)`
   - 否则维持现有 `planDate DESC, status ASC, id DESC`。
3. 其余过滤条件（`my`、租户、管理员豁免、assignee）一行不动。

**验证**

- `mvn -q -pl netsight-server -am package -DskipTests` 通过。
- 部署后带/不带 `sort` 各请求一次，确认顺序差异且 PC 页面默认顺序未变。

## 任务 2：新增工作台页面 `views/m/home.vue`

**结构**

- `van-nav-bar title="工作台"`，右侧 `slot="right"` 放退出图标。
- 点检主卡：标题「点检待办」，大数字 = 待执行 total，副行「逾期 X 项」，`@click` 跳 `/m/inspections`。
- 工单卡：两列「待接单」「维修中」，分别跳 `/m/orders?status=1`、`/m/orders?status=2`。
- 快捷入口：领料申请、我的点检、我的工单。
- `van-pull-refresh` 包裹内容，`onRefresh` 重新计数。

**数据**

- `loadCounts()` 用 `Promise.allSettled` 并发 4 个请求（`pageSize=1`），取 `res.data.total`；单条失败置 `null`，模板显示 `-`。
- 点检请求固定带 `sort=planDateAsc`（与列表一致）。
- 数字为 0 时显示 `0`，不显示成 `-`。

**样式**

- 复用 Linear 浅色 token（`#f7f8f8` 底、白卡、`#5e6ad2` 主色、12px 圆角），与 `orders.vue` 视觉一致，不引入新 UI 库。

## 任务 3：路由与登录落地页切换

**文件**

- `netsight-ui/src/router/mobile.js`
- `netsight-ui/src/permission.js`
- `netsight-ui/src/views/m/login.vue`

**步骤**

1. `mobile.js` 增加 `/m/home` 路由（`component: () => import('@/views/m/home')`，`meta: { title: '工作台' }`）。
2. `permission.js` 第 29 行 `next('/m/orders')` 改为 `next('/m/home')`。
3. `login.vue` 中所有登录成功后的 `replace('/m/orders')`（含自动登录分支）改为 `/m/home`。

**验证**

- 已登录直接访问 `/m/login` 会落到 `/m/home`。
- 未登录访问 `/m/home` 会被送回 `/m/login`。

## 任务 4：入口补齐（工单页 / 点检页互跳）

**文件**

- `netsight-ui/src/views/m/orders.vue`
- `netsight-ui/src/views/m/inspections.vue`

**步骤**

1. `orders.vue` 导航右侧改为两个入口：「我的点检」→ `/m/inspections`、「领料申请」→ `/m/out-requests`（保留原有样式类，宽度不够时可只留文字）。
2. `inspections.vue` 导航左侧加返回「我的工单」→ `/m/orders`。
3. 确认 `orders.vue` 已能读 `this.$route.query.status` 初始化页签；若只在 `mounted` 读一次，切页签后再从工作台进来需 `watch $route.query.status` 重新赋值。

## 任务 5：点检待执行列表分组与「未到期」标识

**文件**

- `netsight-ui/src/views/m/inspections.vue`

**步骤**

1. 列表请求固定带 `sort=planDateAsc`。
2. 计算每组行的日期分类：`overdue`（早于今天且 status=0）、`today`、`future`；用 `computed` 生成带 `groupTitle` 的扁平数组（仅「待执行」页签生效，其他页签原样）。
3. 模板中 `groupTitle` 存在时先渲染分组标题行，再渲染卡片。
4. 未来任务卡片右上角加 `van-tag` plain 灰字「未到期」。
5. 逾期行日期文案用红色，保持现有状态标签逻辑。

**验证**

- 12-22 任务排在列表尾部并带「未到期」。
- 分组标题只在待执行页签出现；切到「已完成」「已逾期」不显示。

## 任务 6：未来任务提前执行二次确认

**文件**

- `netsight-ui/src/views/m/inspection-detail.vue`

**步骤**

1. `startTask()` 开头判断 `this.task.planDate` 与今天（`YYYY-MM-DD` 字符串比较，避免时区问题）。
2. 大于今天 → `this.$dialog.confirm({ message: '该任务计划日期为 ' + planDate + '，尚未到期，确认提前执行？' })`，确认后继续原逻辑，取消 return。
3. 不修改后端 `startTask`。

## 任务 7：构建、部署 115、端到端验证

**构建**

```
$env:Path = "D:\node16;" + $env:Path
cd D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui
npm run build:prod
tar -czf dist.tar.gz -C dist .
```

后端如任务 1 有改动：`mvn clean package -DskipTests`，按 `deploy\_deploy_inspection_115.py` 蓝本上传。

**部署（按项目六步）**

1. 基线：`systemctl is-active nams-server`、`ss -tlnp | grep 8080`、磁盘余量。
2. 备份：`/opt/nams-ui/backups/dist-<时间戳>`；jar 备份到 `/opt/nams-server/backups/` 并打标签。
3. 部署：解压 dist 到 `/opt/nams-ui/dist`（先解到临时目录，校验 index.html 后再替换）。
4. 健康检查：`curl -I http://127.0.0.1/`、`/m/login`、`/m/home`、`/prod-api/...` 均 200。
5. 端到端：用 15657477316 登录（`clientType=m`），工作台数字、点卡片跳转、列表排序、未到期标签、提前执行确认逐项验证；截图留档。
6. 留痕：`/opt/nams-server/RELEASES.md` 追加本次发布记录（时间、分支、commit、变更、备份文件名、健康检查结果）。

## 任务 8：提交与推送

- `_*.py`、`dist.tar.gz`、部署日志不入库。
- 提交信息（中文）：`feat(h5): 新增移动端工作台首页并补齐点检入口`
- 推送 `feature/wechat-mp-full-support`（GitHub 需按 AGENTS.md 的 hosts 绕过方式直连，PAT 走环境变量）。

## 任务 9（可选，需用户确认）：清理 12-20 重复测试任务

1. 只读导出：`SELECT id, task_no, plan_date, status, assignee_id FROM inspection_task WHERE tenant_id=34 AND plan_id=8 AND plan_date='2026-12-20' ORDER BY id;`
2. 输出清单与条数给用户确认，明确保留哪一条。
3. 确认后：先 `mysqldump` 目标行到 `backup` 目录，再 `DELETE FROM inspection_task_device WHERE task_id IN (...)`、`DELETE FROM inspection_task WHERE id IN (...)`（限 `status=0`）。
4. 复验待执行 total 下降，工作台数字同步变化。

## 验收清单

- [ ] `/m/home` 数字与接口 total 一致
- [ ] 四张卡片跳转正确并定位页签
- [ ] 待执行列表升序 + 分组 + 未到期标签
- [ ] 提前执行二次确认
- [ ] PC 端点检列表排序未变
- [ ] 115 部署后手机端真机验证通过
- [ ] RELEASES.md 有本次记录，commit 已推送
