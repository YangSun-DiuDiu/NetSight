<template>
  <div class="app-container">
    <!-- 搜索区 -->
    <el-form :model="queryParams" ref="queryForm" :inline="true" v-show="showSearch" class="ch-search">
      <el-form-item label="渠道类型" prop="channelType">
        <el-select v-model="queryParams.channelType" placeholder="全部类型" clearable size="small" style="width: 180px">
          <el-option-group v-for="g in typeGroups" :key="g.label" :label="g.label">
            <el-option v-for="t in g.types" :key="t" :label="metaName(t)" :value="t" />
          </el-option-group>
        </el-select>
      </el-form-item>
      <el-form-item label="实例名称" prop="channelName">
        <el-input v-model="queryParams.channelName" placeholder="请输入实例名称" clearable size="small" style="width: 180px" @keyup.enter.native="handleQuery" />
      </el-form-item>
      <el-form-item v-if="isSuperAdmin" label="租户" prop="tenantId">
        <el-select v-model="queryParams.tenantId" placeholder="全部租户" clearable size="small" style="width: 180px">
          <el-option v-for="t in tenantOptions" :key="t.id" :label="t.tenantName" :value="t.id" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" size="mini" @click="handleQuery">搜索</el-button>
        <el-button icon="el-icon-refresh" size="mini" @click="resetQuery">重置</el-button>
      </el-form-item>
    </el-form>

    <!-- 统计卡片 -->
    <el-row :gutter="16" class="stat-row">
      <el-col :xs="12" :sm="6">
        <div class="stat-card">
          <div class="stat-icon" style="background:#E8F8F2;color:#10B981"><i class="el-icon-circle-check" /></div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.healthy }}</div>
            <div class="stat-label">正常</div>
          </div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="stat-card">
          <div class="stat-icon" style="background:#FEE2E2;color:#EF4444"><i class="el-icon-warning-outline" /></div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.down }}</div>
            <div class="stat-label">异常</div>
          </div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="stat-card">
          <div class="stat-icon" style="background:#F2F4F8;color:#6B7688"><i class="el-icon-question" /></div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.unknown }}</div>
            <div class="stat-label">未检测</div>
          </div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="stat-card">
          <div class="stat-icon" style="background:#FDF3E7;color:#F59E0B"><i class="el-icon-turn-off" /></div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.disabled }}</div>
            <div class="stat-label">停用</div>
          </div>
        </div>
      </el-col>
    </el-row>

    <!-- 操作按钮区 -->
    <el-row :gutter="10" class="mb8">
      <el-col :span="1.5">
        <el-button v-hasPermi="['alert:channel:add']" type="primary" plain icon="el-icon-plus" size="mini" @click="handleAdd">新增渠道</el-button>
      </el-col>
    </el-row>

    <!-- 渠道实例列表 -->
    <el-table border v-loading="loading" :data="list" class="ch-table">
      <el-table-column label="实例名称" min-width="200" align="left">
        <template slot-scope="scope">
          <div class="ch-name">
            <span>{{ scope.row.channelName }}</span>
            <span v-if="missingRequired(scope.row).length" class="incomplete-tag">待补全</span>
          </div>
          <div class="ch-meta">{{ scope.row.remark || '未填写备注' }}</div>
        </template>
      </el-table-column>
      <el-table-column v-if="isSuperAdmin" label="所属租户" width="150" align="center">
        <template slot-scope="scope">
          <div class="tenant-cell">
            <div class="tenant-name">{{ tenantLabel(scope.row.tenantId) }}</div>
            <div class="tenant-id">ID:{{ scope.row.tenantId }}</div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="渠道类型" width="210" align="left">
        <template slot-scope="scope">
          <span class="channel-cell">
            <i class="channel-dot" :class="channelDotClass(scope.row.channelType)"></i>
            <span class="ch-type">{{ channelTypeName(scope.row.channelType) }}</span>
            <span class="ch-inst">· {{ scope.row.channelType }}</span>
          </span>
        </template>
      </el-table-column>
      <el-table-column label="参数" width="105" align="center">
        <template slot-scope="scope">
          <span class="param-chip" :class="{ 'param-chip--warn': missingRequired(scope.row).length }">{{ configCount(scope.row) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="健康状态" width="110" align="center">
        <template slot-scope="scope">
          <span class="health-cell">
            <i class="health-dot" :class="healthDotClass(scope.row.healthStatus)"></i>
            <span>{{ healthText(scope.row.healthStatus) }}</span>
          </span>
        </template>
      </el-table-column>
      <el-table-column label="最近检查" width="165" align="center">
        <template slot-scope="scope">
          <span class="mono-time">{{ scope.row.lastCheckTime || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="启用" width="90" align="center">
        <template slot-scope="scope">
          <el-switch v-model="scope.row.enabled" :active-value="1" :inactive-value="0" @change="handleStatusChange(scope.row)" />
        </template>
      </el-table-column>
      <el-table-column label="操作" align="center" width="160" class-name="small-padding fixed-width">
        <template slot-scope="scope">
          <el-button v-hasPermi="['alert:channel:edit']" type="text" size="mini" class="op-test" @click="handleTest(scope.row)">测试</el-button>
          <el-button v-hasPermi="['alert:channel:edit']" type="text" size="mini" class="op-edit" @click="handleUpdate(scope.row)">修改</el-button>
          <el-button v-hasPermi="['alert:channel:remove']" type="text" size="mini" class="op-del" @click="handleDelete(scope.row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <pagination v-show="total > 0" :total="total" :page.sync="queryParams.pageNum" :limit.sync="queryParams.pageSize" @pagination="getList" />

    <!-- 新增/修改弹窗 -->
    <el-dialog :title="form.id ? '修改渠道实例' : '新增渠道实例'" :visible.sync="open" width="880px" append-to-body :close-on-click-modal="false" custom-class="ch-dialog">
      <el-form ref="form" :model="form" :rules="rules" label-position="top" class="ch-form">
        <!-- 基础信息 -->
        <div class="ch-section">
          <div class="section-head">
            <div class="section-title">基础信息</div>
            <div class="section-switch">
              <span class="switch-label">启用</span>
              <el-switch v-model="form.enabled" :active-value="1" :inactive-value="0" />
            </div>
          </div>
          <el-row :gutter="18">
            <el-col :span="12">
              <el-form-item label="渠道类型" prop="channelType">
                <el-select v-model="form.channelType" placeholder="请选择渠道类型" style="width: 100%" :disabled="!!form.id" @change="onTypeChange">
                  <el-option-group v-for="g in typeGroups" :key="g.label" :label="g.label">
                    <el-option v-for="t in g.types" :key="t" :label="metaName(t) + '（' + t + '）'" :value="t" />
                  </el-option-group>
                </el-select>
                <div class="field-tip">决定下方参数表单，创建后不可修改</div>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="实例名称" prop="channelName">
                <el-input v-model="form.channelName" placeholder="如：生产环境-PushPlus" />
                <div class="field-tip">同一类型可建多个实例，用于区分环境或账号</div>
              </el-form-item>
            </el-col>
          </el-row>
        </div>

        <!-- 渠道参数（按类型动态生成） -->
        <div class="ch-section">
          <div class="section-head">
            <div class="section-title">渠道参数</div>
            <div v-if="currentFields.length" class="section-hint">{{ currentFields.length }} 项 · 必填 {{ requiredFieldCount }} 项</div>
          </div>
          <div v-if="!form.channelType" class="param-empty">请先选择渠道类型，参数表单将按类型自动生成</div>
          <div v-else-if="!currentFields.length" class="param-empty">该渠道类型无需额外参数</div>
          <el-row v-else :gutter="18">
            <template v-for="(f, idx) in currentFields">
              <el-col :key="idx" :span="f.type === 'textarea' ? 24 : 12">
                <el-form-item :prop="'config_' + f.key">
                  <template slot="label">
                    <span>{{ f.label }}</span>
                    <span v-if="isRequired(f)" class="req-mark">*</span>
                  </template>
                  <el-input v-if="f.type === 'text' || f.type === 'number'" v-model="formConfig[f.key]" :type="f.type === 'number' ? 'number' : 'text'" :placeholder="'请输入' + f.label" />
                  <div v-else-if="f.type === 'password'" class="secret-field">
                    <el-input v-model="formConfig[f.key]" type="password" show-password :placeholder="'请输入' + f.label" />
                    <span class="secret-tag" :class="secretConfigured(f) ? 'st-on' : 'st-off'">{{ secretConfigured(f) ? '已配置' : '未配置' }}</span>
                  </div>
                  <el-input v-else-if="f.type === 'textarea'" v-model="formConfig[f.key]" type="textarea" :rows="3" :placeholder="'请输入' + f.label" />
                  <el-switch v-else-if="f.type === 'switch'" v-model="formConfig[f.key]" />
                  <el-select v-else-if="f.type && f.type.indexOf('select:') === 0" v-model="formConfig[f.key]" :placeholder="'请选择' + f.label" style="width: 100%">
                    <el-option v-for="opt in f.type.substring(7).split(',')" :key="opt" :label="opt" :value="opt" />
                  </el-select>
                  <div v-if="f.hint" class="field-tip">{{ f.hint }}</div>
                </el-form-item>
              </el-col>
            </template>
          </el-row>
        </div>

        <!-- 备注 -->
        <div class="ch-section">
          <div class="section-head">
            <div class="section-title">备注</div>
          </div>
          <el-form-item label-width="0">
            <el-input v-model="form.remark" type="textarea" :rows="2" placeholder="如：仅用于设备离线短信，生产环境专用" />
          </el-form-item>
        </div>
      </el-form>

      <!-- 配置 JSON 预览 -->
      <div v-if="showConfigJson" class="json-wrap">
        <pre class="json-preview">{{ configJsonPreview }}</pre>
        <div class="field-tip">密钥字段以掩码显示；保存时保留掩码或留空将沿用原值</div>
      </div>

      <div slot="footer" class="dialog-footer ch-footer">
        <el-button icon="el-icon-document" @click="showConfigJson = !showConfigJson">{{ showConfigJson ? '收起' : '查看' }}配置 JSON</el-button>
        <div class="footer-right">
          <el-button @click="open = false">取 消</el-button>
          <el-button type="primary" :loading="submitLoading" @click="submitForm">保 存</el-button>
        </div>
      </div>
    </el-dialog>

    <!-- 测试渠道连通性弹窗：显式填写本次测试目标，仅本次生效、不落库 -->
    <el-dialog title="测试渠道连通性" :visible.sync="testOpen" width="520px" append-to-body :close-on-click-modal="false" custom-class="ch-dialog test-dialog" @closed="onTestClosed">
      <div class="test-head">
        <span class="channel-cell">
          <i class="channel-dot" :class="channelDotClass(testRow.channelType)"></i>
          <span class="ch-type">{{ channelTypeName(testRow.channelType) }}</span>
          <span class="ch-inst">· {{ testRow.channelName }}</span>
        </span>
        <el-tag size="mini" :type="testRow.enabled === 1 ? 'success' : 'info'">{{ testRow.enabled === 1 ? '已启用' : '已停用' }}</el-tag>
      </div>

      <div class="ch-section test-section">
        <div class="section-head">
          <div class="section-title">测试目标</div>
          <div class="section-hint">{{ testField ? '仅本次生效，不保存' : '无需填写' }}</div>
        </div>
        <el-form v-if="testField" label-position="top" class="test-form" @submit.native.prevent>
          <el-form-item :label="testField.label">
            <el-input v-model="testTarget" :placeholder="testField.placeholder" clearable @keyup.enter.native="submitTest" />
            <div class="field-tip">{{ testField.tip }}</div>
          </el-form-item>
        </el-form>
        <div v-else class="param-empty">{{ testNoTargetText }}</div>
      </div>

      <div v-if="testResult" class="test-result" :class="testResult.success ? 'tr-ok' : 'tr-fail'">
        <div class="tr-title">
          <i :class="testResult.success ? 'el-icon-circle-check' : 'el-icon-circle-close'" />
          <span>{{ testResult.success ? '发送成功' : '发送失败' }}</span>
          <span v-if="testResult.costTime != null" class="tr-cost">{{ testResult.costTime }}ms</span>
        </div>
        <div v-if="testResult.maskedTarget" class="tr-line">目标：{{ testResult.maskedTarget }}</div>
        <div v-if="testResult.thirdPartyMsgId" class="tr-line">回执：{{ testResult.thirdPartyMsgId }}</div>
        <div v-if="!testResult.success && testResult.errorMsg" class="tr-line tr-msg">{{ testResult.errorMsg }}</div>
      </div>

      <div slot="footer" class="dialog-footer ch-footer">
        <div class="footer-right">
          <el-button @click="testOpen = false">取 消</el-button>
          <el-button type="primary" :loading="testLoading" :disabled="!!testField && !testTarget" @click="submitTest">发送测试</el-button>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import { listChannel, channelOptions, getChannel, addChannel, updateChannel, delChannel, getChannelMeta, changeChannelStatus, testChannel } from '@/api/alert/channel'
import tenantColumn from '@/mixins/tenantColumn'

export default {
  name: 'AlertChannel',
  mixins: [tenantColumn],
  data() {
    return {
      loading: true,
      submitLoading: false,
      showSearch: true,
      list: [],
      total: 0,
      channelMeta: [],
      stats: { healthy: 0, down: 0, unknown: 0, disabled: 0 },
      // 渠道类型分组（与 CHANNEL_META 类型一一对应）
      typeGroups: [
        { label: '短信通知', types: ['aliyun_sms', 'tencent_sms'] },
        { label: '微信', types: ['wechat', 'wechat_app', 'wechat_work'] },
        { label: '群机器人 / 推送', types: ['dingtalk', 'feishu', 'serverchan', 'pushplus'] },
        { label: '邮件', types: ['email'] },
        { label: '通用 Webhook', types: ['webhook'] }
      ],
      queryParams: { pageNum: 1, pageSize: 10, channelType: undefined, channelName: undefined, tenantId: undefined },
      open: false,
      showConfigJson: false,
      // 测试弹窗状态（target 仅前端内存保存，便于同一会话重复测试；不写库、不进 localStorage）
      testOpen: false,
      testLoading: false,
      testRow: {},
      testTarget: '',
      testResult: null,
      testTargets: {},
      lastTestAt: {},
      form: { id: undefined, channelType: undefined, channelName: undefined, enabled: 1, remark: undefined },
      formConfig: {},
      rules: {
        channelType: [{ required: true, message: '请选择渠道类型', trigger: 'change' }],
        channelName: [{ required: true, message: '请输入实例名称', trigger: 'blur' }]
      }
    }
  },
  computed: {
    currentFields() {
      const m = this.channelMeta.find(x => x.type === this.form.channelType)
      return m ? m.fields : []
    },
    requiredFieldCount() {
      return this.currentFields.filter(f => this.isRequired(f)).length
    },
    configJsonPreview() {
      try {
        return JSON.stringify(this.formConfig || {}, null, 2)
      } catch (e) {
        return '{}'
      }
    },
    /* 测试弹窗的目标输入项：按渠道类型动态切换；null 表示该类型无需目标 */
    testField() {
      const t = this.testRow.channelType
      if (t === 'aliyun_sms' || t === 'tencent_sms') {
        return {
          label: '接收手机号',
          placeholder: '如：13800138000，多个用逗号分隔（最多 3 个）',
          tip: '将真实发送 1 条测试短信，按条计费；仅本次生效'
        }
      }
      if (t === 'wechat') {
        return {
          label: '微信 openid',
          placeholder: '请输入接收测试消息的 openid',
          tip: '用户需已关注该服务号，且 openid 属于本实例的 appId'
        }
      }
      if (t === 'wechat_app') {
        return {
          label: '企业微信成员账号（UserID）',
          placeholder: '请输入成员账号，多个用逗号分隔',
          tip: '是企业微信通讯录中的 UserID，不是微信 openid'
        }
      }
      if (t === 'email') {
        return {
          label: '接收邮箱',
          placeholder: '如：ops@example.com，多个用逗号分隔（最多 3 个）',
          tip: '测试邮件直接发送到该邮箱；仅本次生效'
        }
      }
      if (t === 'pushplus') {
        return {
          label: 'PushPlus 测试 Token',
          placeholder: '请输入接收测试消息的 PushPlus Token',
          tip: '仅覆盖本次发送，不保存、不回写渠道实例配置'
        }
      }
      return null
    },
    testNoTargetText() {
      const t = this.testRow.channelType
      if (t === 'serverchan') return '该类型使用渠道配置的 SendKey 发送，无需填写接收人'
      if (t === 'webhook') return '该类型发往渠道配置的 Webhook 地址，无需填写接收人'
      return '该类型发往渠道配置的群机器人地址，无需填写接收人'
    }
  },
  created() {
    this.loadMeta()
    this.getList()
    this.refreshStats()
  },
  methods: {
    loadMeta() {
      getChannelMeta().then(data => { this.channelMeta = data || [] })
    },
    getList() {
      this.loading = true
      listChannel(this.queryParams).then(data => {
        this.list = data.rows || []
        this.total = data.total || 0
        this.loading = false
        this.refreshStats()
      }).catch(() => { this.loading = false })
    },
    /* 统计卡基于全量选项聚合，避免分页口径不全 */
    refreshStats() {
      channelOptions().then(rows => {
        const s = { healthy: 0, down: 0, unknown: 0, disabled: 0 }
        ;(rows || []).forEach(r => {
          if (r.enabled === 0) { s.disabled++; return }
          if (r.healthStatus === 'healthy') s.healthy++
          else if (r.healthStatus === 'down') s.down++
          else s.unknown++
        })
        this.stats = s
      }).catch(() => {})
    },
    metaName(t) {
      const m = this.channelMeta.find(x => x.type === t)
      return m ? m.name : t
    },
    channelTypeName(t) {
      const m = this.channelMeta.find(x => x.type === t)
      return m ? m.name : (t || '未知渠道')
    },
    /* 与消息模板页统一的通道色点：短信蓝 / 推送橙 / 微信绿 / 其他灰 */
    channelDotClass(t) {
      if (t === 'aliyun_sms' || t === 'tencent_sms' || t === 'sms') return 'dot-sms'
      if (t === 'pushplus') return 'dot-push'
      if (t === 'wechat') return 'dot-wx'
      return 'dot-web'
    },
    healthDotClass(s) {
      if (s === 'healthy') return 'hd-ok'
      if (s === 'down') return 'hd-down'
      return 'hd-unknown'
    },
    healthText(s) {
      if (s === 'healthy') return '正常'
      if (s === 'down') return '异常'
      return '未检测'
    },
    isRequired(f) {
      return f && (f.required === true || f.required === 'true')
    },
    isEmptyVal(v) {
      return v === null || v === undefined || String(v).trim() === ''
    },
    rowConfig(row) {
      try { return JSON.parse(row.configJson || '{}') } catch (e) { return {} }
    },
    /* 必填项中尚未填写的字段（用于「待补全」标记与参数 chip 告警态） */
    missingRequired(row) {
      const m = this.channelMeta.find(x => x.type === row.channelType)
      if (!m || !m.fields) return []
      const cfg = this.rowConfig(row)
      return m.fields.filter(f => this.isRequired(f) && this.isEmptyVal(cfg[f.key]))
    },
    /* 密钥类字段是否已配置：编辑回显时值为掩码占位（含 ****），非空即视为已配置 */
    secretConfigured(f) {
      return f.type === 'password' && !this.isEmptyVal(this.formConfig[f.key])
    },
    /* 已配置参数项 / 该类型参数总数：列表返回值中密钥已掩码，但键仍可统计 */
    configCount(row) {
      const m = this.channelMeta.find(x => x.type === row.channelType)
      const total = m && m.fields ? m.fields.length : 0
      let filled = 0
      try {
        const cfg = this.rowConfig(row)
        filled = Object.keys(cfg).filter(k => !this.isEmptyVal(cfg[k])).length
      } catch (e) {
        filled = 0
      }
      return total ? filled + '/' + total : String(filled)
    },
    onTypeChange() {
      this.formConfig = {}
      this.showConfigJson = false
    },
    handleQuery() { this.queryParams.pageNum = 1; this.getList() },
    resetQuery() { this.queryParams = { pageNum: 1, pageSize: 10, channelType: undefined, channelName: undefined, tenantId: undefined }; this.getList() },
    handleAdd() {
      this.form = { id: undefined, channelType: undefined, channelName: undefined, enabled: 1, remark: undefined }
      this.formConfig = {}
      this.showConfigJson = false
      this.open = true
      this.$nextTick(() => { this.$refs.form && this.$refs.form.clearValidate() })
    },
    handleUpdate(row) {
      getChannel(row.id).then(data => {
        this.form = { id: data.id, channelType: data.channelType, channelName: data.channelName, enabled: data.enabled, remark: data.remark }
        let cfg = {}
        try { cfg = data.configJson ? JSON.parse(data.configJson) : {} } catch (e) { cfg = {} }
        // 短信模板号/变量名已收口到注册表，编辑回显不暴露存量遗留键
        this.formConfig = this.stripLegacySmsKeys(data.channelType, cfg)
        this.showConfigJson = false
        this.open = true
        this.$nextTick(() => { this.$refs.form && this.$refs.form.clearValidate() })
      })
    },
    /* 短信渠道遗留的模板号/变量名键不再进入表单与提交报文；微信 templateId 保留不动 */
    stripLegacySmsKeys(channelType, cfg) {
      if (channelType !== 'aliyun_sms' && channelType !== 'tencent_sms') return { ...(cfg || {}) }
      const out = { ...(cfg || {}) }
      ;['templateCode', 'templateId', 'templateVarNames'].forEach(k => delete out[k])
      return out
    },
    submitForm() {
      this.$refs.form.validate(valid => {
        if (!valid) return
        const payload = {
          id: this.form.id,
          channelType: this.form.channelType,
          channelName: this.form.channelName,
          enabled: this.form.enabled,
          remark: this.form.remark,
          configJson: JSON.stringify(this.stripLegacySmsKeys(this.form.channelType, this.formConfig))
        }
        this.submitLoading = true
        const req = payload.id ? updateChannel(payload) : addChannel(payload)
        req.then(() => {
          this.$message.success(payload.id ? '修改成功' : '新增成功')
          this.open = false
          this.getList()
        }).finally(() => { this.submitLoading = false })
      })
    },
    handleStatusChange(row) {
      changeChannelStatus(row.id, row.enabled).then(() => {
        this.$message.success(row.enabled === 1 ? '已启用' : '已停用')
        this.refreshStats()
      }).catch(() => {
        // 回滚开关态
        row.enabled = row.enabled === 1 ? 0 : 1
      })
    },
    /* 打开测试弹窗：先选目标再发送，避免依赖渠道配置里的默认接收人 */
    handleTest(row) {
      this.testRow = row
      this.testResult = null
      // PushPlus 的 token 属凭据，不记忆回显；其余目标在当前会话内保留，便于重复测试
      this.testTarget = row.channelType === 'pushplus' ? '' : (this.testTargets[row.id] || '')
      this.testOpen = true
    },
    submitTest() {
      const row = this.testRow
      const target = (this.testTarget || '').trim()
      if (this.testField && !target) {
        this.$message.warning('请填写' + this.testField.label)
        return
      }
      // 同一渠道 10 秒冷却，防止连点导致短信重复计费
      const now = Date.now()
      const last = this.lastTestAt[row.id] || 0
      if (now - last < 10000) {
        this.$message.warning('操作过于频繁，请 ' + Math.ceil((10000 - (now - last)) / 1000) + ' 秒后再试')
        return
      }
      if (row.channelType !== 'pushplus' && target) {
        this.$set(this.testTargets, row.id, target)
      }
      this.lastTestAt[row.id] = now
      this.testLoading = true
      this.testResult = null
      testChannel(row.id, target).then(data => {
        this.testResult = data || { success: false, errorMsg: '接口返回为空' }
        if (this.testResult.success) {
          this.$message.success('测试成功')
          this.getList()
        }
      }).catch(() => {
        this.testResult = { success: false, errorMsg: '测试请求失败，请检查网络或后端服务' }
      }).finally(() => { this.testLoading = false })
    },
    onTestClosed() {
      this.testResult = null
    },
    handleDelete(row) {
      this.$confirm('确认删除渠道「' + row.channelName + '」？', '提示', { type: 'warning' }).then(() => {
        return delChannel(row.id)
      }).then(() => {
        this.$message.success('删除成功')
        this.getList()
      }).catch(() => {})
    }
  }
}
</script>

<style scoped>
/* ---------- 列表 ---------- */
.ch-table ::v-deep th.el-table__cell {
  background: #F7F9FC;
  color: #6B7688;
  font-weight: 600;
}
.ch-table ::v-deep .el-table__row td.el-table__cell {
  padding-top: 13px;
  padding-bottom: 13px;
}
.ch-name {
  font-size: 13.5px;
  font-weight: 500;
  color: #1F2937;
  display: flex;
  align-items: center;
  gap: 8px;
}
.incomplete-tag {
  flex: none;
  font-size: 11px;
  font-weight: 500;
  color: #F59E0B;
  background: #FDF3E7;
  border-radius: 4px;
  padding: 1px 6px;
}
.ch-meta {
  font-size: 12px;
  color: #98A1B0;
  margin-top: 3px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.channel-cell {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  max-width: 100%;
}
.channel-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex: none;
}
.dot-sms { background: #205CF5; }
.dot-push { background: #E6A23C; }
.dot-wx { background: #1AAD19; }
.dot-web { background: #8A93A3; }
.ch-type { font-size: 12.5px; color: #4B5563; }
.ch-inst { font-size: 12px; color: #98A1B0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.param-chip {
  display: inline-block;
  font-size: 11px;
  color: #205CF5;
  background: #EDF2FF;
  border-radius: 4px;
  padding: 1px 6px;
}
.param-chip--warn {
  color: #F59E0B;
  background: #FDF3E7;
}
.secret-field {
  display: flex;
  align-items: center;
  gap: 8px;
}
.secret-field .el-input { flex: 1; }
.secret-tag {
  flex: none;
  font-size: 11px;
  border-radius: 4px;
  padding: 2px 8px;
}
.st-on { color: #1AAD19; background: #E8F8F2; }
.st-off { color: #98A1B0; background: #F2F4F8; }
.health-cell {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: #4B5563;
}
.health-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex: none;
}
.hd-ok { background: #1AAD19; }
.hd-down { background: #F56C6C; }
.hd-unknown { background: #C4CAD6; }
.mono-time {
  font-family: Consolas, "SFMono-Regular", monospace;
  font-size: 12px;
  color: #6B7280;
}
.op-edit { color: #205CF5; }
.op-test { color: #10B981; }
.op-del { color: #F56C6C; }

/* ---------- 弹窗分区 ---------- */
.ch-form { padding: 2px 4px 0; }
.ch-section {
  border: 1px solid #EDF0F5;
  border-radius: 10px;
  padding: 16px 18px;
  margin-bottom: 16px;
  background: #fff;
}
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
}
.section-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: #344054;
}
.section-title::before {
  content: "";
  width: 3px;
  height: 13px;
  background: #205CF5;
  border-radius: 2px;
}
.section-hint { font-size: 11.5px; color: #98A1B0; }
.section-switch {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 13px;
  color: #4B5563;
}
.switch-label { font-size: 13px; color: #4B5563; }
.field-tip {
  font-size: 11.5px;
  color: #98A1B0;
  margin-top: 4px;
  line-height: 1.5;
}
.req-mark {
  color: #F56C6C;
  font-size: 13px;
  margin-left: 3px;
  font-style: normal;
}
.param-empty {
  font-size: 12px;
  color: #98A1B0;
  padding: 18px 0;
  text-align: center;
  background: #FBFCFE;
  border: 1px dashed #E5E9F0;
  border-radius: 8px;
}

/* ---------- 配置 JSON ---------- */
.json-wrap { padding: 0 4px; }
.json-preview {
  background: #1e1e1e;
  color: #d4d4d4;
  border-radius: 6px;
  padding: 10px 12px;
  font-size: 12px;
  font-family: Consolas, monospace;
  overflow-x: auto;
  white-space: pre;
  margin: 0 0 6px;
}

/* ---------- 测试弹窗 ---------- */
.test-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 14px;
  margin-bottom: 14px;
  border-bottom: 1px solid #EDF0F5;
}
.test-section { margin-bottom: 0; }
.test-form { margin-bottom: -18px; }
.test-result {
  margin-top: 14px;
  border-radius: 8px;
  padding: 12px 14px;
  font-size: 12.5px;
  line-height: 1.6;
}
.tr-ok { background: #E8F8F2; border: 1px solid #C9EEDF; color: #0F766E; }
.tr-fail { background: #FEF2F2; border: 1px solid #FBD5D5; color: #B91C1C; }
.tr-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 600;
}
.tr-cost { margin-left: auto; font-family: Consolas, monospace; font-size: 11.5px; font-weight: 400; opacity: .8; }
.tr-line { margin-top: 4px; font-size: 12px; word-break: break-all; }
.tr-msg { font-family: Consolas, "SFMono-Regular", monospace; font-size: 11.5px; }

/* ---------- 底部操作栏 ---------- */
.ch-footer { display: flex; align-items: center; }
.footer-right { margin-left: auto; display: flex; gap: 10px; }
</style>
