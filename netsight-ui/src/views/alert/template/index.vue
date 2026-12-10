<template>
  <div class="app-container">
    <!-- 搜索区 -->
    <el-form :model="queryParams" ref="queryForm" :inline="true" v-show="showSearch" class="tpl-search">
      <el-form-item label="模板名称" prop="templateName">
        <el-input v-model="queryParams.templateName" placeholder="请输入模板名称" clearable size="small" style="width: 180px" @keyup.enter.native="handleQuery" />
      </el-form-item>
      <el-form-item label="通道" prop="channelType">
        <el-select v-model="queryParams.channelType" placeholder="适用通道" clearable size="small" style="width: 140px">
          <el-option v-for="t in channelTypeOptions" :key="t.value" :label="t.label" :value="t.value" />
        </el-select>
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

    <!-- 操作按钮区 -->
    <el-row :gutter="10" class="mb8">
      <el-col :span="1.5">
        <el-button v-hasPermi="['alert:template:add']" type="primary" plain icon="el-icon-plus" size="mini" @click="handleAdd">新增模板</el-button>
      </el-col>
    </el-row>

    <!-- 模板列表 -->
    <el-table border v-loading="loading" :data="templateList" class="tpl-table">
      <el-table-column label="模板编码" width="210" align="left">
        <template slot-scope="scope">
          <span class="tpl-code">{{ scope.row.templateCode }}</span>
        </template>
      </el-table-column>
      <el-table-column label="模板名称" width="220" align="left">
        <template slot-scope="scope">
          <div class="tpl-name">{{ scope.row.templateName }}</div>
          <el-tag v-if="scope.row.needsConfig === 1" size="mini" type="warning" class="needs-tag">待配置</el-tag>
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
      <el-table-column label="绑定通道" width="215" align="left">
        <template slot-scope="scope">
          <span class="channel-cell">
            <i class="channel-dot" :class="channelDotClass(scope.row.channelType)"></i>
            <span class="ch-type">{{ familyText(scope.row.channelType) }}</span>
            <span v-if="instanceName(scope.row)" class="ch-inst">· {{ instanceName(scope.row) }}</span>
          </span>
        </template>
      </el-table-column>
      <el-table-column label="模板内容" min-width="280" align="left">
        <template slot-scope="scope">
          <span class="content-cell">{{ contentSummary(scope.row) }}</span>
          <span v-if="contentVarCount(scope.row) > 0" class="ph-chip">{{ contentVarCount(scope.row) }} 变量</span>
        </template>
      </el-table-column>
      <el-table-column label="启用" width="90" align="center">
        <template slot-scope="scope">
          <el-switch v-model="scope.row.enabled" :active-value="1" :inactive-value="0" @change="handleEnabledChange(scope.row)" />
        </template>
      </el-table-column>
      <el-table-column label="操作" align="center" width="110" class-name="small-padding fixed-width">
        <template slot-scope="scope">
          <el-button v-hasPermi="['alert:template:edit']" type="text" size="mini" class="op-edit" @click="handleUpdate(scope.row)">修改</el-button>
          <el-button v-hasPermi="['alert:template:remove']" type="text" size="mini" class="op-del" @click="handleDelete(scope.row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <pagination v-show="total > 0" :total="total" :page.sync="queryParams.pageNum" :limit.sync="queryParams.pageSize" @pagination="getList" />

    <!-- 新增/修改弹窗 -->
    <el-dialog :title="templateForm.id ? '修改消息模板' : '新增消息模板'" :visible.sync="open" width="960px" append-to-body :close-on-click-modal="false" custom-class="tpl-dialog">
      <el-form ref="templateForm" :model="templateForm" :rules="templateRules" label-position="top" class="tpl-form">
        <!-- 基础信息 -->
        <div class="tpl-section">
          <div class="section-head">
            <div class="section-title">基础信息</div>
            <div class="section-switch">
              <span class="switch-label">启用</span>
              <el-switch v-model="templateForm.enabled" :active-value="1" :inactive-value="0" />
            </div>
          </div>
          <el-row :gutter="18">
            <el-col :span="12">
              <el-form-item label="模板名称" prop="templateName">
                <el-input v-model="templateForm.templateName" placeholder="如：设备离线告警" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="业务类型" prop="templateCode">
                <el-select v-model="templateForm.templateCode" :disabled="!!templateForm.id" placeholder="选择业务类型" style="width: 100%" @change="onBizTypeChange">
                  <el-option label="设备离线通知（device_offline）" value="device_offline" />
                  <el-option label="工单派单通知（order_dispatch）" value="order_dispatch" />
                  <el-option label="登录验证码（login_code，系统内置）" value="login_code" />
                </el-select>
                <div class="field-tip">模板编码即业务类型，创建后不可修改；登录验证码模板由系统内置，一般无需新建</div>
              </el-form-item>
            </el-col>
          </el-row>
          <el-row :gutter="18">
            <el-col :span="12">
              <el-form-item label="绑定通道" prop="channelId">
                <el-select v-model="templateForm.channelId" placeholder="选择已配置好参数的通道实例" style="width: 100%" @change="onChannelChange">
                  <el-option v-for="ch in enabledChannelInstances" :key="ch.id"
                    :label="channelTypeName(ch.channelType) + ' · ' + ch.channelName" :value="ch.id" />
                </el-select>
                <div class="field-tip">仅列出本租户已启用实例，通道类型随实例自动确定</div>
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="通道类型">
                <el-input :value="familyText(templateForm.channelType)" disabled placeholder="选择通道后自动识别" />
              </el-form-item>
            </el-col>
          </el-row>
        </div>

        <!-- 模板内容（短信 / 推送类） -->
        <div class="tpl-section" v-if="templateForm.channelType !== 'wechat'">
          <div class="section-head">
            <div class="section-title">模板内容</div>
            <div class="section-hint">{{ contentLength }} 字符 · {{ formVarCount }} 个变量</div>
          </div>
          <div class="editor-wrap">
            <div class="editor">
              <div class="editor-toolbar" v-pre>
                <span class="toolbar-tip">正文占位符格式 {{变量名}}，点击右侧变量插入到光标处</span>
              </div>
              <el-input ref="contentTextarea" v-model="templateForm.content" type="textarea" :rows="10" class="content-textarea"
                :placeholder="'支持占位符：{{device_name}} {{device_ip}} {{device_type}} {{location}} {{severity}} {{time}} {{content}}'" />
            </div>
            <div class="var-panel">
              <div class="var-search">
                <el-input v-model="varKeyword" size="mini" prefix-icon="el-icon-search" placeholder="搜索变量或说明" />
              </div>
              <div v-if="templateForm.templateCode" class="var-panel-tip">当前业务类型：{{ bizTypeLabel(templateForm.templateCode) }}</div>
              <div v-if="varsDegraded" class="var-panel-tip warn">变量清单加载失败，当前展示内置常用变量</div>
              <div v-loading="varsLoading" class="var-scroll">
                <div v-if="!hasVariables && !varsLoading" class="var-empty">请先选择业务类型查看可用变量</div>
                <div v-for="v in filteredVariables" :key="v.varName" class="var-item" @click="insertVariable(v.varName)">
                  <div class="var-head">
                    <span class="var-name">{{ v.varName }}</span>
                  </div>
                  <div v-if="v.description" class="var-desc">{{ v.description }}</div>
                  <div v-if="v.example" class="var-example">示例：{{ v.example }}</div>
                </div>
              </div>
              <div class="var-foot">点击变量插入到光标位置</div>
            </div>
          </div>
        </div>

        <!-- 短信物理模板契约（R15/D9；渠道页不出现这些字段） -->
        <div class="tpl-section" v-if="isSmsFamily">
          <div class="section-head">
            <div class="section-title">短信物理模板契约</div>
            <div class="section-hint">供应商模板号 + 有序变量映射</div>
          </div>
          <el-alert v-if="needsConfigWarning" type="warning" :closable="false" show-icon
            title="未配置供应商模板号：启用前必须补齐 SMS_xxx，或先关闭「启用」存为待配置草稿"
            style="margin-bottom:12px" />
          <div v-if="specLegacy" class="var-panel-tip warn">历史模板未包含有序变量映射（旧 paramMap 形态），请按供应商模板重新映射后保存</div>
          <el-form-item label="供应商模板号">
            <el-input v-model="providerTemplateCode" placeholder="如 SMS_512231197，可空" style="max-width:320px" />
            <div class="field-tip">阿里云控制台审核通过的模板编号；已启用模板必须填写，否则请先关闭「启用」存为待配置草稿</div>
          </el-form-item>
          <div class="spec-head">
            <span>供应商变量名</span><span>平台变量</span><span>必填</span><span>顺序 / 操作</span>
          </div>
          <div v-for="(v, index) in specVars" :key="index" class="spec-row">
            <el-input v-model="v.provider" placeholder="如 deviceName" />
            <el-select v-model="v.source" filterable placeholder="选择业务变量" style="width:100%">
              <el-option v-for="opt in variableList" :key="opt.varName"
                :label="opt.varName + (opt.label ? '（' + opt.label + '）' : '')" :value="opt.varName" />
            </el-select>
            <el-switch v-model="v.required" :active-value="true" :inactive-value="false" />
            <div class="spec-ops">
              <el-button type="text" icon="el-icon-top" :disabled="index === 0" @click="moveSpecVar(index, -1)" />
              <el-button type="text" icon="el-icon-bottom" :disabled="index === specVars.length - 1" @click="moveSpecVar(index, 1)" />
              <el-button type="text" icon="el-icon-close" @click="removeSpecVar(index)" />
            </div>
          </div>
          <div class="map-actions">
            <el-button size="mini" icon="el-icon-plus" @click="addSpecVar">添加变量</el-button>
            <el-button size="mini" icon="el-icon-magic-stick" @click="fillRecommendedSpec">按推荐映射填充</el-button>
          </div>
          <div class="field-tip">顺序必须与供应商模板变量顺序一致；供应商变量名与平台变量均不可重复；推荐仅作填充，最终以供应商审核模板为准</div>
        </div>

        <!-- 微信公众号渠道 -->
        <template v-if="templateForm.channelType === 'wechat'">
          <div class="tpl-section">
            <div class="section-head"><div class="section-title">微信配置</div></div>
            <el-row :gutter="18">
              <el-col :span="12">
                <el-form-item label="微信模板 ID">
                  <el-input v-model="wechatTemplateId" placeholder="公众号后台模板 ID；留空则使用渠道默认模板 ID" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <el-form-item label="跳转 URL">
                  <el-input v-model="wechatUrl" placeholder="如 http://www.netsightplus.cn/m/orders；留空使用渠道默认" />
                </el-form-item>
              </el-col>
            </el-row>
          </div>

          <div class="tpl-section">
            <div class="section-head">
              <div class="section-title">字段映射</div>
              <div class="section-hint">{{ wechatFields.length }} 个字段 · 业务类型 {{ bizTypeLabel(templateForm.templateCode) }}</div>
            </div>
            <div class="map-head">
              <span>字段名</span><span>变量</span><span>默认值</span><span></span>
            </div>
            <div v-for="(f, index) in wechatFields" :key="index" class="map-row">
              <el-input v-model="f.key" placeholder="如 thing2" class="map-key" />
              <div class="map-value">
                <el-input ref="wechatValueInput" v-model="f.value" :placeholder="'如 {{device_name}}'" />
                <el-popover placement="bottom" trigger="click" width="280" :ref="'wechatVarPop' + index" popper-class="wechat-var-pop">
                  <div class="var-pop-body">
                    <div v-if="!hasVariables" class="var-empty">请先选择业务类型加载变量</div>
                    <div v-for="v in flattenVariables" :key="v.varName" class="var-item" @click="insertWechatVariable(index, v.varName)">
                      <div class="var-head">
                        <span class="var-name">{{ v.varName }}</span>
                        <i v-if="isRequired(v)" class="req-dot" title="必填"></i>
                      </div>
                      <div v-if="v.description" class="var-desc">{{ v.description }}</div>
                      <div v-if="v.example" class="var-example">示例：{{ v.example }}</div>
                    </div>
                  </div>
                  <el-button slot="reference" size="mini" icon="el-icon-document-add" :disabled="!hasVariables">变量</el-button>
                </el-popover>
              </div>
              <el-input v-model="f.defaultValue" placeholder="变量为空时显示" />
              <el-button type="text" class="map-del" @click="removeWechatField(index)"><i class="el-icon-close"></i></el-button>
            </div>
            <div class="map-actions">
              <el-button size="mini" icon="el-icon-plus" @click="addWechatField">添加字段</el-button>
              <el-button size="mini" icon="el-icon-refresh" @click="resetWechatFields">恢复默认 5 字段</el-button>
              <el-button size="mini" icon="el-icon-view" @click="showWechatJson = !showWechatJson">{{ showWechatJson ? '隐藏' : '查看' }}原始 JSON</el-button>
            </div>
            <el-input v-if="showWechatJson" type="textarea" :rows="6" readonly :value="wechatJsonPreview" class="json-preview" />
            <div class="field-tip" v-pre>
              字段名须匹配微信模板字段（thing/phrase/character_string/number/amount/date/time 等），变量可用
              {{device_name}}、{{device_ip}}、{{event_state}}、{{event_title}}、{{severity_text}}、{{location}}、{{content}}、{{time}}
            </div>
          </div>
        </template>
      </el-form>
      <div slot="footer" class="dialog-footer tpl-footer">
        <el-button icon="el-icon-view" :loading="previewLoading" @click="openPreview">预 览</el-button>
        <div class="footer-right">
          <el-button @click="open = false">取 消</el-button>
          <el-button type="primary" :loading="submitLoading" @click="submitForm">保 存</el-button>
        </div>
      </div>
    </el-dialog>

    <!-- 渲染预览弹窗 -->
    <el-dialog title="模板渲染预览" :visible.sync="previewOpen" width="640px" append-to-body :close-on-click-modal="false">
      <div v-loading="previewLoading">
        <el-tag v-if="previewLocal" type="info" size="mini" style="margin-bottom:10px">本地预览，未联调后端</el-tag>
        <el-alert v-if="previewResult && !previewResult.found && previewResult.message" :title="previewResult.message" type="warning" :closable="false" style="margin-bottom:12px" />
        <template v-if="previewResult">
          <div class="preview-block">
            <div class="preview-label">标题</div>
            <div class="preview-value">{{ previewResult.title || '（无标题）' }}</div>
          </div>
          <div class="preview-block">
            <div class="preview-label">正文</div>
            <div class="preview-value preview-content">{{ previewResult.content || '（无正文）' }}</div>
          </div>
          <div v-if="previewResult.missingVars && previewResult.missingVars.length" class="preview-block">
            <div class="preview-label">缺失变量</div>
            <el-tag v-for="m in previewResult.missingVars" :key="m" size="mini" type="danger" style="margin-right:6px;margin-bottom:6px">{{ m }}</el-tag>
          </div>
          <div class="preview-block">
            <el-button size="mini" icon="el-icon-document" @click="showPayload = !showPayload">{{ showPayload ? '收起' : '查看' }}Payload JSON</el-button>
            <pre v-if="showPayload" class="payload-json">{{ previewResult.payloadJson || '{}' }}</pre>
          </div>
        </template>
        <div v-if="!previewResult && !previewLoading" style="color:#909399">暂无预览结果</div>
      </div>
      <div slot="footer" class="dialog-footer">
        <el-button @click="previewOpen = false">关 闭</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import { listTemplate, addTemplate, updateTemplate, delTemplate, listBizVariables, previewTemplate } from '@/api/alert/template'
import { channelOptions } from '@/api/alert/channel'
import Pagination from '@/components/Pagination'
import tenantColumn from '@/mixins/tenantColumn'
import { isRequired, extractPlaceholders, renderTemplateLocally, buildSampleVars, FALLBACK_VARIABLES } from '@/utils/messageVars'

export default {
  name: 'AlertTemplate',
  components: { Pagination },
  mixins: [tenantColumn],
  data() {
    return {
      loading: false,
      showSearch: true,
      templateList: [],
      total: 0,
      channelInstanceList: [],
      varKeyword: '',
      queryParams: {
        pageNum: 1,
        pageSize: 10,
        templateName: undefined,
        channelType: undefined,
        tenantId: undefined
      },
      channelTypeOptions: [
        { value: 'sms', label: '短信' },
        { value: 'wechat', label: '微信公众号' },
        { value: 'pushplus', label: 'PushPlus 推送' }
      ],
      open: false,
      submitLoading: false,
      wechatFields: [],
      wechatTemplateId: '',
      wechatUrl: '',
      showWechatJson: false,
      variableList: [],
      varsLoading: false,
      varsDegraded: false,
      providerTemplateCode: '',
      specVars: [],
      specLegacy: false,
      previewOpen: false,
      previewLoading: false,
      previewLocal: false,
      previewResult: null,
      showPayload: false,
      templateForm: {
        id: undefined,
        templateCode: '',
        templateName: '',
        channelType: '',
        channelId: undefined,
        content: '',
        enabled: 1
      },
      templateRules: {
        templateCode: [{ required: true, message: '请选择业务类型', trigger: 'change' }],
        templateName: [{ required: true, message: '模板名称不能为空', trigger: 'blur' }],
        channelId: [{ required: true, message: '请选择绑定通道', trigger: 'change' }],
        content: [{ required: true, message: '模板内容不能为空', trigger: 'blur' }]
      }
    }
  },
  computed: {
    enabledChannelInstances() {
      return this.channelInstanceList.filter(c => c.enabled === 1 || c.enabled === '1')
    },
    wechatJsonPreview() {
      return JSON.stringify(this.buildWechatContent(), null, 2)
    },
    isSmsFamily() {
      return ['sms', 'aliyun_sms', 'tencent_sms'].indexOf(this.templateForm.channelType) >= 0
    },
    needsConfigWarning() {
      return this.isSmsFamily && this.templateForm.enabled === 1 && !(this.providerTemplateCode || '').trim()
    },
    filteredVariables() {
      const kw = (this.varKeyword || '').trim().toLowerCase()
      if (!kw) return this.variableList
      return this.variableList.filter(v =>
        (v.varName || '').toLowerCase().includes(kw) ||
        (v.description || '').toLowerCase().includes(kw))
    },
    hasVariables() {
      return this.variableList && this.variableList.length > 0
    },
    flattenVariables() {
      return this.variableList
    },
    contentLength() {
      return (this.templateForm.content || '').length
    },
    formVarCount() {
      return extractPlaceholders(this.templateForm.content).length
    }
  },
  created() {
    this.getList()
    this.loadChannels()
    this.loadBizVariables()
  },
  methods: {
    // 模板内直接调用，需暴露到 Vue 实例（导入函数默认不在 this 上）
    isRequired,
    loadChannels() {
      channelOptions().then(rows => {
        this.channelInstanceList = rows || []
      }).catch(() => { this.channelInstanceList = [] })
    },
    loadBizVariables(bizType) {
      if (!bizType) {
        this.variableList = []
        return
      }
      this.varsLoading = true
      this.varsDegraded = false
      listBizVariables(bizType).then(rows => {
        // 后端 VariableDef 序列化为 key/label/type/example/description，
        // 归一化为页面既有 varName 口径；FALLBACK_VARIABLES 本身已是 varName 口径
        this.variableList = (rows || []).map(v => ({
          ...v,
          varName: v.key || v.varName
        }))
      }).catch(() => {
        // 变量清单请求失败：降级为内置常用变量并给出灰色提示，不阻断编辑
        this.variableList = FALLBACK_VARIABLES.slice()
        this.varsDegraded = true
      }).finally(() => { this.varsLoading = false })
    },
    onBizTypeChange(code) {
      this.varKeyword = ''
      this.loadBizVariables(code)
    },
    bizTypeLabel(code) {
      return { device_offline: '设备离线', order_dispatch: '工单派单', login_code: '登录验证码' }[code] || code
    },
    familyOfInstance(instanceType) {
      if (instanceType === 'aliyun_sms' || instanceType === 'tencent_sms' || instanceType === 'sms') return 'sms'
      if (instanceType === 'wechat' || instanceType === 'wechat_mp') return 'wechat'
      if (instanceType === 'pushplus') return 'pushplus'
      return instanceType
    },
    // ---------- 短信物理模板契约（R15/D9） ----------
    addSpecVar() {
      this.specVars.push({ provider: '', source: '', required: true })
    },
    removeSpecVar(index) {
      this.specVars.splice(index, 1)
    },
    moveSpecVar(index, delta) {
      const to = index + delta
      if (to < 0 || to >= this.specVars.length) return
      const rows = this.specVars.slice()
      const tmp = rows[index]
      rows[index] = rows[to]
      rows[to] = tmp
      this.specVars = rows
    },
    fillRecommendedSpec() {
      const defaults = {
        device_offline: [
          { provider: 'deviceName', source: 'device_name', required: true },
          { provider: 'deviceIp', source: 'device_ip', required: true },
          { provider: 'time', source: 'time', required: true },
          { provider: 'location', source: 'location', required: false },
          { provider: 'tenantName', source: 'tenant_name', required: false }
        ],
        order_dispatch: [
          { provider: 'orderNo', source: 'order_no', required: true },
          { provider: 'repairerName', source: 'repairer_name', required: true },
          { provider: 'deviceName', source: 'device_name', required: true },
          { provider: 'deviceIp', source: 'device_ip', required: true }
        ],
        login_code: [
          { provider: 'code', source: 'code', required: true }
        ]
      }
      const rows = defaults[this.templateForm.templateCode]
      if (!rows) {
        this.$modal.msgWarning('当前业务类型暂无推荐映射，请手工添加')
        return
      }
      this.specVars = rows.map(r => ({ ...r }))
    },
    validateSpecVars() {
      const seenProvider = {}
      const seenSource = {}
      for (let i = 0; i < this.specVars.length; i++) {
        const row = this.specVars[i]
        const provider = (row.provider || '').trim()
        const source = (row.source || '').trim()
        if (!provider) { this.$modal.msgError('第 ' + (i + 1) + ' 行供应商变量名不能为空'); return false }
        if (!source) { this.$modal.msgError('第 ' + (i + 1) + ' 行平台变量不能为空'); return false }
        if (seenProvider[provider]) { this.$modal.msgError('第 ' + (i + 1) + ' 行供应商变量名[' + provider + ']重复'); return false }
        if (seenSource[source]) { this.$modal.msgError('第 ' + (i + 1) + ' 行平台变量[' + source + ']重复'); return false }
        seenProvider[provider] = true
        seenSource[source] = true
      }
      return true
    },
    buildRenderSpecJson() {
      return JSON.stringify({
        providerTemplateCode: (this.providerTemplateCode || '').trim(),
        vars: this.specVars.map(v => ({
          provider: (v.provider || '').trim(),
          source: (v.source || '').trim(),
          required: v.required === true
        }))
      })
    },
    parseRenderSpecJson(json) {
      if (!json) return { providerTemplateCode: '', vars: [], legacy: false }
      try {
        const obj = JSON.parse(json)
        const vars = Array.isArray(obj.vars) ? obj.vars.map(v => ({
          provider: v.provider || '',
          source: v.source || '',
          required: v.required === true
        })) : []
        return {
          providerTemplateCode: obj.providerTemplateCode || '',
          vars: vars,
          legacy: !Array.isArray(obj.vars) && !!obj.paramMap
        }
      } catch (e) {
        return { providerTemplateCode: '', vars: [], legacy: true }
      }
    },
    getList() {
      this.loading = true
      listTemplate(this.queryParams).then(response => {
        this.templateList = response.rows
        this.total = response.total
        this.loading = false
      }).catch(() => { this.loading = false })
    },
    handleQuery() {
      this.queryParams.pageNum = 1
      this.getList()
    },
    resetQuery() {
      this.resetForm('queryForm')
      this.handleQuery()
    },
    onChannelChange(id) {
      // 选中实例后自动带出 channelType 作为类型兜底
      const ch = this.channelInstanceList.find(c => c.id === id)
      if (ch) {
        // 模板侧 channel_type 存族类型；实例类型仅用于通道下拉展示与渲染路由
        this.templateForm.channelType = this.familyOfInstance(ch.channelType)
        if (ch.channelType === 'wechat') {
          const cfg = this.parseChannelConfig(ch)
          this.wechatTemplateId = cfg.templateId || ''
          this.wechatUrl = cfg.url || ''
          if (!this.wechatFields.length) this.resetWechatFields()
        } else {
          this.wechatTemplateId = ''
          this.wechatUrl = ''
          this.wechatFields = []
        }
      }
    },
    parseChannelConfig(ch) {
      try {
        return ch && ch.configJson ? JSON.parse(ch.configJson) : {}
      } catch (e) {
        return {}
      }
    },
    defaultWechatFields() {
      return [
        { key: 'thing2', value: '{{device_name}}', defaultValue: '未知设备' },
        { key: 'phrase9', value: '{{event_state}}', defaultValue: '告警' },
        { key: 'character_string11', value: '{{device_ip}}', defaultValue: '-' },
        { key: 'thing17', value: '{{location}}', defaultValue: '未登记位置' },
        { key: 'phrase20', value: '{{severity_text}}', defaultValue: '一般' }
      ]
    },
    resetWechatFields() {
      this.wechatFields = this.defaultWechatFields()
    },
    addWechatField() {
      this.wechatFields.push({ key: '', value: '', defaultValue: '' })
    },
    removeWechatField(index) {
      this.wechatFields.splice(index, 1)
    },
    buildWechatContent() {
      return {
        templateId: this.wechatTemplateId || '',
        url: this.wechatUrl || '',
        fields: this.wechatFields.map(f => ({
          key: (f.key || '').trim(),
          value: (f.value || '').trim(),
          default: f.defaultValue || ''
        }))
      }
    },
    validateWechatFields() {
      if (!this.wechatFields.length) {
        this.$modal.msgError('请至少添加一个微信模板字段')
        return false
      }
      for (const f of this.wechatFields) {
        if (!f.key || !/^[A-Za-z][A-Za-z0-9_]*$/.test(f.key.trim())) {
          this.$modal.msgError('微信模板字段名不合法：' + (f.key || '空'))
          return false
        }
        if (!f.value || !f.value.trim()) {
          this.$modal.msgError('字段 ' + f.key + ' 的变量不能为空')
          return false
        }
      }
      return true
    },
    handleAdd() {
      this.templateForm = { id: undefined, templateCode: '', templateName: '', channelType: '', channelId: undefined, content: '', enabled: 1 }
      this.wechatTemplateId = ''
      this.wechatUrl = ''
      this.showWechatJson = false
      this.varKeyword = ''
      this.providerTemplateCode = ''
      this.specVars = []
      this.specLegacy = false
      this.resetWechatFields()
      this.resetPanelState()
      this.open = true
      this.$nextTick(() => this.$refs.templateForm && this.$refs.templateForm.clearValidate())
    },
    handleUpdate(row) {
      this.templateForm = {
        id: row.id,
        templateCode: row.templateCode,
        templateName: row.templateName,
        channelType: this.familyOfInstance(row.channelType),
        channelId: row.channelId,
        content: row.content,
        enabled: row.enabled
      }
      this.wechatTemplateId = ''
      this.wechatUrl = ''
      this.wechatFields = []
      this.showWechatJson = false
      this.varKeyword = ''
      this.resetPanelState()
      this.providerTemplateCode = ''
      this.specVars = []
      this.specLegacy = false
      if (this.templateForm.channelType !== 'wechat') {
        const spec = this.parseRenderSpecJson(row.renderSpecJson)
        this.providerTemplateCode = spec.providerTemplateCode
        this.specVars = spec.vars
        this.specLegacy = spec.legacy
      }
      if (row.templateCode) {
        // 编辑时按业务类型加载变量清单（仅作用于变量面板与预览，不写回编码）
        this.loadBizVariables(row.templateCode)
      }
      if (this.templateForm.channelType === 'wechat') {
        try {
          const obj = JSON.parse(row.content || '{}')
          this.wechatTemplateId = obj.templateId || ''
          this.wechatUrl = obj.url || ''
          this.wechatFields = (obj.fields || []).map(f => ({
            key: f.key,
            value: f.value,
            defaultValue: f.default || ''
          }))
          if (!this.wechatFields.length) this.resetWechatFields()
        } catch (e) {
          this.resetWechatFields()
        }
      }
      this.open = true
      this.$nextTick(() => this.$refs.templateForm && this.$refs.templateForm.clearValidate())
    },
    submitForm() {
      if (this.templateForm.channelType === 'wechat') {
        if (!this.validateWechatFields()) return
        this.templateForm.content = JSON.stringify(this.buildWechatContent())
      }
      if (this.isSmsFamily) {
        if (!this.validateSpecVars()) return
        if (this.specLegacy && this.specVars.length === 0) {
          this.$modal.msgError('该模板为旧 paramMap 契约，请先按供应商模板完成变量映射再保存')
          return
        }
        if (this.templateForm.enabled === 1 && !(this.providerTemplateCode || '').trim()) {
          this.$modal.msgError('已启用模板必须填写供应商模板号；请填写 SMS_xxx，或先关闭「启用」存为待配置草稿')
          return
        }
        this.templateForm.renderSpecJson = this.buildRenderSpecJson()
        this.templateForm.specVersion = 2
      }
      this.$refs.templateForm.validate(valid => {
        if (!valid) return
        const unknown = this.unknownPlaceholders()
        if (unknown.length) {
          // 非强制阻断：提示后可选择继续保存，避免影响历史模板
          this.$modal.confirm('正文包含未在当前业务类型变量清单中的占位符：' + unknown.join('、') + '。仍要保存吗？').then(() => {
            this.submitRequest()
          }).catch(() => {})
          return
        }
        this.submitRequest()
      })
    },
    submitRequest() {
      this.submitLoading = true
      const request = this.templateForm.id ? updateTemplate(this.templateForm) : addTemplate(this.templateForm)
      request.then(() => {
        this.$modal.msgSuccess(this.templateForm.id ? '修改成功' : '新增成功')
        this.open = false
        this.getList()
      }).finally(() => { this.submitLoading = false })
    },
    resetPanelState() {
      this.variableList = []
      this.varsLoading = false
      this.varsDegraded = false
      this.previewOpen = false
      this.previewLoading = false
      this.previewLocal = false
      this.previewResult = null
      this.showPayload = false
    },
    insertVariable(varName) {
      const token = '{{' + varName + '}}'
      const comp = this.$refs.contentTextarea
      const el = comp && (comp.textarea || (comp.$el && comp.$el.querySelector('textarea')))
      if (el && typeof el.selectionStart === 'number') {
        const start = el.selectionStart
        const end = el.selectionEnd
        const val = this.templateForm.content || ''
        this.templateForm.content = val.slice(0, start) + token + val.slice(end)
        this.$nextTick(() => {
          const pos = start + token.length
          el.focus()
          try { el.setSelectionRange(pos, pos) } catch (e) { /* 焦点位置恢复失败时忽略 */ }
        })
      } else {
        this.templateForm.content = (this.templateForm.content || '') + token
      }
    },
    insertWechatVariable(index, varName) {
      const field = this.wechatFields[index]
      if (!field) return
      const token = '{{' + varName + '}}'
      field.value = (field.value || '') + token
      const popRef = this.$refs['wechatVarPop' + index]
      if (popRef && popRef.doClose) popRef.doClose()
      this.$nextTick(() => {
        const inputs = this.$refs.wechatValueInput
        const comp = inputs && inputs[index]
        const el = comp && (comp.$el && comp.$el.querySelector('input, textarea'))
        if (el) {
          el.focus()
          try { el.setSelectionRange(el.value.length, el.value.length) } catch (e) { /* 忽略 */ }
        }
      })
    },
    previewSourceText() {
      if (this.templateForm.channelType === 'wechat') {
        return this.wechatFields.map(f => f.value || '').join('\n')
      }
      return this.templateForm.content || ''
    },
    collectSourceTexts() {
      const texts = [this.templateForm.content || '']
      if (this.templateForm.channelType === 'wechat') {
        this.wechatFields.forEach(f => texts.push(f.value || ''))
      }
      return texts
    },
    unknownPlaceholders() {
      // 变量清单为空（未选业务类型或未加载）时不做校验，避免阻断历史模板保存
      if (!this.variableList.length) return []
      const known = new Set(this.variableList.map(v => v.varName))
      const unknown = []
      this.collectSourceTexts().forEach(text => {
        extractPlaceholders(text).forEach(name => {
          if (!known.has(name) && !unknown.includes(name)) unknown.push(name)
        })
      })
      return unknown
    },
    openPreview() {
      this.previewOpen = true
      this.previewResult = null
      this.previewLocal = false
      this.showPayload = false
      this.doPreview()
    },
    doPreview() {
      this.previewLoading = true
      const vars = buildSampleVars(this.variableList)
      const payload = {
        bizType: this.templateForm.templateCode || undefined,
        channelType: this.templateForm.channelType,
        channelId: this.templateForm.channelId,
        vars: vars
      }
      previewTemplate(payload).then(data => {
        this.previewResult = data || {}
      }).catch(() => {
        // 后端不可用（404/网络错误）：浏览器内本地兜底渲染，并明确标注未联调
        this.previewLocal = true
        const local = renderTemplateLocally(this.previewSourceText(), vars)
        this.previewResult = {
          found: true,
          title: '',
          content: local.rendered,
          payloadJson: JSON.stringify(vars, null, 2),
          missingVars: local.missing
        }
      }).finally(() => { this.previewLoading = false })
    },
    handleEnabledChange(row) {
      updateTemplate(row).then(() => {
        this.$modal.msgSuccess(row.enabled === 1 ? '已启用' : '已停用')
      }).catch(() => {
        row.enabled = row.enabled === 1 ? 0 : 1
      })
    },
    handleDelete(row) {
      this.$modal.confirm('确认删除模板「' + row.templateName + '」吗？').then(() => {
        return delTemplate(row.id)
      }).then(() => {
        this.getList()
        this.$modal.msgSuccess('删除成功')
      }).catch(() => {})
    },
    instanceName(row) {
      if (!row.channelId) return ''
      const ch = this.channelInstanceList.find(c => c.id === row.channelId)
      return ch ? ch.channelName : ''
    },
    // 渠道实例类型 → 中文名（绑定通道下拉、实例名展示）
    channelTypeName(t) {
      return { aliyun_sms: '阿里云短信', wechat: '微信公众号', pushplus: 'PushPlus 推送' }[t] || t
    },
    // 模板族类型 → 中文名（列表列、表单只读字段）；兼容历史实例类型值
    familyText(t) {
      return { sms: '短信', aliyun_sms: '短信', wechat: '微信公众号', pushplus: 'PushPlus 推送' }[t] || (t || '未选择')
    },
    channelDotClass(t) {
      if (t === 'pushplus') return 'dot-push'
      if (t === 'aliyun_sms' || t === 'sms') return 'dot-sms'
      if (t === 'wechat') return 'dot-wx'
      return 'dot-web'
    },
    contentSummary(row) {
      if (row.channelType === 'wechat') {
        let fields = 0
        try {
          const obj = JSON.parse(row.content || '{}')
          fields = (obj.fields || []).length
        } catch (e) { fields = 0 }
        return fields ? `JSON · ${fields} 个字段` : 'JSON 字段映射'
      }
      return row.content || ''
    },
    contentVarCount(row) {
      if (row.channelType === 'wechat') {
        try {
          const obj = JSON.parse(row.content || '{}')
          const vals = (obj.fields || []).map(f => f.value || '')
          return vals.reduce((acc, v) => acc + extractPlaceholders(v).length, 0)
        } catch (e) { return 0 }
      }
      return extractPlaceholders(row.content).length
    }
  }
}
</script>

<style scoped>
/* ---------- 列表 ---------- */
.tpl-table ::v-deep th.el-table__cell {
  background: #F7F9FC;
  color: #6B7688;
  font-weight: 600;
}
.tpl-table ::v-deep .el-table__row td.el-table__cell {
  padding-top: 13px;
  padding-bottom: 13px;
}
.tpl-code {
  display: inline-block;
  font-family: "SFMono-Regular", Consolas, "Liberation Mono", monospace;
  font-size: 12px;
  color: #4B5563;
  background: #F3F5F9;
  border: 1px solid #EBEEF4;
  padding: 3px 7px;
  border-radius: 5px;
  letter-spacing: -.01em;
}
.tpl-name {
  font-size: 13.5px;
  font-weight: 500;
  color: #1F2937;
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
.content-cell {
  color: #6B7280;
  font-size: 12.5px;
  margin-right: 8px;
}
.ph-chip {
  display: inline-block;
  font-size: 11px;
  color: #205CF5;
  background: #EDF2FF;
  border-radius: 4px;
  padding: 1px 6px;
}
.op-edit { color: #205CF5; }
.op-del { color: #F56C6C; }

/* ---------- 弹窗分区 ---------- */
.tpl-form { padding: 2px 4px 0; }
.tpl-section {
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
.field-tip {
  font-size: 11.5px;
  color: #98A1B0;
  margin-top: 4px;
  line-height: 1.5;
}
.code-input ::v-deep .el-input__inner {
  font-family: Consolas, monospace;
  font-size: 12.5px;
}
.opt-remark { float: right; color: #909399; font-size: 12px; }

/* 内容编辑区 + 变量面板 */
.editor-wrap { display: flex; gap: 14px; }
.editor {
  flex: 1;
  min-width: 0;
  border: 1px solid #DCDFE6;
  border-radius: 8px;
  overflow: hidden;
}
.editor-toolbar {
  display: flex;
  align-items: center;
  padding: 8px 12px;
  background: #FAFBFD;
  border-bottom: 1px solid #EEF1F6;
}
.toolbar-tip { font-size: 12px; color: #98A1B0; }
.content-textarea ::v-deep textarea {
  border: none;
  border-radius: 0;
  min-height: 212px;
  line-height: 1.8;
}
.var-panel {
  width: 292px;
  flex: none;
  border: 1px solid #EDF0F5;
  border-radius: 8px;
  background: #FBFCFE;
  display: flex;
  flex-direction: column;
  min-height: 280px;
}
.var-search { padding: 10px 10px 8px; }
.var-panel-tip {
  font-size: 11.5px;
  color: #98A1B0;
  margin: 0 10px 8px;
  line-height: 1.4;
}
.var-panel-tip.warn { color: #E6A23C; }
.var-scroll { flex: 1; overflow-y: auto; padding: 0 8px 8px; }
.var-group {
  font-size: 11px;
  color: #98A1B0;
  font-weight: 600;
  letter-spacing: .04em;
  padding: 8px 6px 4px;
  display: flex;
  justify-content: space-between;
}
.var-group span { color: #B4BAC6; font-weight: 400; }
.var-item { padding: 6px 8px; border-radius: 5px; cursor: pointer; }
.var-item:hover { background: #EEF3FF; }
.var-head { display: flex; align-items: center; gap: 6px; }
.var-name {
  font-family: Consolas, monospace;
  font-size: 12px;
  color: #205CF5;
}
.req-dot {
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: #F56C6C;
  flex: none;
}
.var-desc { font-size: 11.5px; color: #606266; margin-top: 2px; }
.var-example { font-size: 11.5px; color: #909399; margin-top: 2px; }
.var-empty { font-size: 12px; color: #909399; padding: 16px 0; text-align: center; }
.var-foot {
  font-size: 11px;
  color: #A8B0BE;
  text-align: center;
  padding: 8px 0 2px;
  border-top: 1px dashed #EDF0F5;
  margin-top: 6px;
}

/* 微信字段映射 */
.map-head,
.map-row {
  display: grid;
  grid-template-columns: 190px 1fr 170px 32px;
  gap: 10px;
  align-items: center;
}
.map-head {
  font-size: 11.5px;
  color: #98A1B0;
  padding: 0 2px 8px;
}
.map-row { padding: 7px 2px; border-top: 1px solid #F4F6FA; }
.map-value { display: flex; align-items: center; gap: 8px; }
.map-value .el-input { flex: 1; }
.map-del { color: #C4CAD6; padding: 0; }
.map-del:hover { color: #F56C6C; }
.map-actions { margin-top: 10px; }
.json-preview { margin-top: 10px; }

/* 短信物理模板契约 */
.needs-tag { margin-left: 6px; }
.spec-head,
.spec-row {
  display: grid;
  grid-template-columns: 190px 1fr 90px 120px;
  gap: 10px;
  align-items: center;
}
.spec-head { font-size: 11.5px; color: #98A1B0; padding: 0 2px 8px; }
.spec-row { padding: 7px 2px; border-top: 1px solid #F4F6FA; }
.spec-ops { display: flex; align-items: center; gap: 2px; }
.spec-ops .el-button { padding: 0 4px; }

/* 底部操作栏 */
.tpl-footer { display: flex; align-items: center; }
.footer-right { margin-left: auto; display: flex; gap: 10px; }

/* 预览弹窗 */
.preview-block { margin-bottom: 14px; }
.preview-label { font-size: 12px; color: #909399; margin-bottom: 4px; }
.preview-value { font-size: 14px; color: #303133; line-height: 1.6; white-space: pre-wrap; }
.preview-content { background: #f5f7fa; border-radius: 6px; padding: 10px; }
.payload-json {
  background: #1e1e1e;
  color: #d4d4d4;
  border-radius: 6px;
  padding: 10px;
  font-size: 12px;
  font-family: monospace;
  overflow-x: auto;
  white-space: pre;
}
</style>

<!-- 弹层挂载到 body，scoped 样式不生效，单独提供非 scoped 样式 -->
<style>
.wechat-var-pop .var-pop-body {
  max-height: 280px;
  overflow-y: auto;
}
.wechat-var-pop .var-item {
  padding: 6px 8px;
  border-radius: 5px;
  cursor: pointer;
}
.wechat-var-pop .var-item:hover { background: #f5f7fa; }
.wechat-var-pop .var-head { display: flex; align-items: center; gap: 6px; }
.wechat-var-pop .var-name {
  font-family: Consolas, monospace;
  font-size: 12px;
  color: #205CF5;
}
.wechat-var-pop .var-desc { font-size: 11.5px; color: #606266; margin-top: 2px; }
.wechat-var-pop .var-example { font-size: 11.5px; color: #909399; margin-top: 2px; }
.wechat-var-pop .var-empty { font-size: 12px; color: #909399; padding: 12px 0; text-align: center; }
</style>
