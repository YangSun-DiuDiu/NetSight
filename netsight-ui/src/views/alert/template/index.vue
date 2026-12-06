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
          <div class="tpl-meta">{{ groupCount(scope.row.templateCode) > 1 ? '模板组 · ' + groupCount(scope.row.templateCode) + ' 个通道' : '独立模板' }}</div>
        </template>
      </el-table-column>
      <el-table-column label="绑定通道" width="215" align="left">
        <template slot-scope="scope">
          <span class="channel-cell">
            <i class="channel-dot" :class="channelDotClass(scope.row.channelType)"></i>
            <span class="ch-type">{{ channelTypeName(scope.row.channelType) }}</span>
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
              <el-form-item label="模板编码" prop="templateCode">
                <el-input v-model="templateForm.templateCode" :disabled="!!templateForm.id" class="code-input" placeholder="如 tpl_order_dispatch">
                  <el-button v-if="!!templateForm.id" slot="append" icon="el-icon-document-copy" @click="copyCode">复制</el-button>
                </el-input>
                <div class="field-tip">编码相同的模板自动归为一组，创建后不可修改</div>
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
                <el-input :value="channelTypeName(templateForm.channelType)" disabled placeholder="选择通道后自动识别" />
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
              <div v-if="activeSceneCode" class="var-panel-tip">当前场景：{{ currentScene ? currentScene.sceneName : templateForm.templateCode || '未填写' }}</div>
              <div v-if="varsDegraded" class="var-panel-tip warn">变量清单加载失败，当前展示内置常用变量</div>
              <div v-loading="varsLoading" class="var-scroll">
                <div v-if="!hasVariables && !varsLoading" class="var-empty">请先选择场景查看可用变量</div>
                <template v-if="hasVariables">
                  <template v-if="filteredVariables.public.length">
                    <div class="var-group">公共变量 <span>{{ filteredVariables.public.length }}</span></div>
                    <div v-for="v in filteredVariables.public" :key="v.varName" class="var-item" @click="insertVariable(v.varName)">
                      <div class="var-head">
                        <span class="var-name">{{ v.varName }}</span>
                        <i v-if="isRequired(v)" class="req-dot" title="必填"></i>
                      </div>
                      <div v-if="v.description" class="var-desc">{{ v.description }}</div>
                      <div v-if="v.example" class="var-example">示例：{{ v.example }}</div>
                    </div>
                  </template>
                  <template v-if="filteredVariables.group.length">
                    <div class="var-group">场景变量组 <span>{{ filteredVariables.group.length }}</span></div>
                    <div v-for="v in filteredVariables.group" :key="v.varName" class="var-item" @click="insertVariable(v.varName)">
                      <div class="var-head">
                        <span class="var-name">{{ v.varName }}</span>
                        <i v-if="isRequired(v)" class="req-dot" title="必填"></i>
                      </div>
                      <div v-if="v.description" class="var-desc">{{ v.description }}</div>
                      <div v-if="v.example" class="var-example">示例：{{ v.example }}</div>
                    </div>
                  </template>
                  <template v-if="filteredVariables.scene.length">
                    <div class="var-group">场景专属变量 <span>{{ filteredVariables.scene.length }}</span></div>
                    <div v-for="v in filteredVariables.scene" :key="v.varName" class="var-item" @click="insertVariable(v.varName)">
                      <div class="var-head">
                        <span class="var-name">{{ v.varName }}</span>
                        <i v-if="isRequired(v)" class="req-dot" title="必填"></i>
                      </div>
                      <div v-if="v.description" class="var-desc">{{ v.description }}</div>
                      <div v-if="v.example" class="var-example">示例：{{ v.example }}</div>
                    </div>
                  </template>
                  <template v-if="filteredVariables.other.length">
                    <div class="var-group">其他变量 <span>{{ filteredVariables.other.length }}</span></div>
                    <div v-for="v in filteredVariables.other" :key="v.varName" class="var-item" @click="insertVariable(v.varName)">
                      <div class="var-head">
                        <span class="var-name">{{ v.varName }}</span>
                        <i v-if="isRequired(v)" class="req-dot" title="必填"></i>
                      </div>
                      <div v-if="v.description" class="var-desc">{{ v.description }}</div>
                      <div v-if="v.example" class="var-example">示例：{{ v.example }}</div>
                    </div>
                  </template>
                </template>
              </div>
              <div class="var-foot">点击变量插入到光标位置</div>
            </div>
          </div>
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
            <el-form-item label="场景变量" class="wechat-scene">
              <el-select v-model="activeSceneCode" placeholder="选择场景后加载变量" size="mini" style="width: 100%" @change="onSceneChange">
                <el-option v-for="s in sceneList" :key="s.sceneCode" :label="s.sceneName" :value="s.sceneCode">
                  <span>{{ s.sceneName }}</span>
                  <span v-if="s.remark" class="opt-remark">{{ s.remark }}</span>
                </el-option>
              </el-select>
              <div class="field-tip">当前模板编码：{{ templateForm.templateCode || '未填写' }}；场景仅影响变量清单与预览</div>
            </el-form-item>
          </div>

          <div class="tpl-section">
            <div class="section-head">
              <div class="section-title">字段映射</div>
              <div class="section-hint">{{ wechatFields.length }} 个字段 · 场景 {{ templateForm.templateCode || '未填写' }}</div>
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
                    <div v-if="!hasVariables" class="var-empty">请先选择场景加载变量</div>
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
import { listTemplate, addTemplate, updateTemplate, delTemplate, listTemplateScenes, listTemplateVariables, previewTemplate } from '@/api/alert/template'
import { channelOptions } from '@/api/alert/channel'
import Pagination from '@/components/Pagination'
import { groupVariables, isRequired, extractPlaceholders, renderTemplateLocally, buildSampleVars, FALLBACK_VARIABLES } from '@/utils/messageVars'

export default {
  name: 'AlertTemplate',
  components: { Pagination },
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
        channelType: undefined
      },
      channelTypeOptions: [
        { value: 'aliyun_sms', label: '阿里云短信' },
        { value: 'tencent_sms', label: '腾讯云短信' },
        { value: 'sms', label: '短信（通用）' },
        { value: 'wechat', label: '微信公众号' },
        { value: 'dingtalk', label: '钉钉群机器人' },
        { value: 'wechat_work', label: '企业微信群机器人' },
        { value: 'wechat_app', label: '企业微信应用消息' },
        { value: 'feishu', label: '飞书群机器人' },
        { value: 'serverchan', label: 'Server酱' },
        { value: 'pushplus', label: 'PushPlus 推送' },
        { value: 'email', label: '邮件' },
        { value: 'webhook', label: '通用 Webhook' }
      ],
      open: false,
      submitLoading: false,
      wechatFields: [],
      wechatTemplateId: '',
      wechatUrl: '',
      showWechatJson: false,
      sceneList: [],
      activeSceneCode: '',
      variableList: [],
      varsLoading: false,
      varsDegraded: false,
      activeGroups: ['public', 'group', 'scene', 'other'],
      previewOpen: false,
      previewLoading: false,
      previewLocal: false,
      previewResult: null,
      showPayload: false,
      templateForm: {
        id: undefined,
        templateCode: '',
        templateName: '',
        channelType: 'wechat',
        channelId: undefined,
        content: '',
        enabled: 1
      },
      templateRules: {
        templateCode: [{ required: true, message: '模板编码不能为空', trigger: 'blur' }],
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
    currentScene() {
      return this.sceneList.find(s => s.sceneCode === this.activeSceneCode) || null
    },
    variableGroups() {
      return groupVariables(this.variableList, this.currentScene)
    },
    filteredVariables() {
      const kw = (this.varKeyword || '').trim().toLowerCase()
      if (!kw) return this.variableGroups
      const match = v => !kw || (v.varName || '').toLowerCase().includes(kw) || (v.description || '').toLowerCase().includes(kw)
      return {
        public: this.variableGroups.public.filter(match),
        group: this.variableGroups.group.filter(match),
        scene: this.variableGroups.scene.filter(match),
        other: this.variableGroups.other.filter(match)
      }
    },
    hasVariables() {
      return this.variableList && this.variableList.length > 0
    },
    flattenVariables() {
      const g = this.variableGroups
      return g.public.concat(g.group).concat(g.scene).concat(g.other)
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
    this.loadScenes()
  },
  methods: {
    // 模板内直接调用，需暴露到 Vue 实例（导入函数默认不在 this 上）
    isRequired,
    loadChannels() {
      channelOptions().then(rows => {
        this.channelInstanceList = rows || []
      }).catch(() => { this.channelInstanceList = [] })
    },
    loadScenes() {
      listTemplateScenes().then(rows => {
        this.sceneList = rows || []
        this.correctSceneAfterLoaded()
      }).catch(() => { this.sceneList = [] })
    },
    correctSceneAfterLoaded() {
      // 场景清单异步返回后校正：已按模板编码带出场景但变量清单为空时，再拉一次
      if (this.activeSceneCode && !this.variableList.length) {
        this.loadVariables(this.activeSceneCode)
      }
    },
    onSceneChange(sceneCode) {
      this.loadVariables(sceneCode)
    },
    loadVariables(sceneCode) {
      this.varsLoading = true
      this.varsDegraded = false
      listTemplateVariables(sceneCode).then(rows => {
        this.variableList = rows || []
      }).catch(() => {
        // 变量清单请求失败：降级为内置常用变量并给出灰色提示，不阻断编辑
        this.variableList = FALLBACK_VARIABLES.slice()
        this.varsDegraded = true
      }).finally(() => { this.varsLoading = false })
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
        this.templateForm.channelType = ch.channelType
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
      this.templateForm = { id: undefined, templateCode: '', templateName: '', channelType: 'wechat', channelId: undefined, content: '', enabled: 1 }
      this.wechatTemplateId = ''
      this.wechatUrl = ''
      this.showWechatJson = false
      this.varKeyword = ''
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
        channelType: row.channelType,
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
      if (row.templateCode) {
        // 模板编码与场景编码同口径：编辑时自动带出场景并加载变量；仅作用于变量清单与预览，不写回模板编码
        this.activeSceneCode = row.templateCode
        this.loadVariables(row.templateCode)
      }
      if (row.channelType === 'wechat') {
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
      this.$refs.templateForm.validate(valid => {
        if (!valid) return
        const unknown = this.unknownPlaceholders()
        if (unknown.length) {
          // 非强制阻断：提示后可选择继续保存，避免影响历史模板
          this.$modal.confirm('正文包含未在当前场景变量清单中的占位符：' + unknown.join('、') + '。仍要保存吗？').then(() => {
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
      this.activeSceneCode = ''
      this.variableList = []
      this.varsLoading = false
      this.varsDegraded = false
      this.previewOpen = false
      this.previewLoading = false
      this.previewLocal = false
      this.previewResult = null
      this.showPayload = false
    },
    copyCode() {
      const text = this.templateForm.templateCode || ''
      if (!text) return
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text).then(() => {
          this.$modal.msgSuccess('编码已复制')
        }).catch(() => this.$modal.msgSuccess(text))
      } else {
        this.$modal.msgSuccess(text)
      }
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
      // 变量清单为空（未选场景或未加载）时不做校验，避免阻断历史模板保存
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
        sceneCode: this.activeSceneCode || undefined,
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
    groupCount(code) {
      if (!code) return 1
      return this.templateList.filter(r => r.templateCode === code).length
    },
    instanceName(row) {
      if (!row.channelId) return ''
      const ch = this.channelInstanceList.find(c => c.id === row.channelId)
      return ch ? ch.channelName : ''
    },
    channelLabel(row) {
      // 优先显示绑定的具体通道实例名，否则显示类型名
      if (row.channelId) {
        const ch = this.channelInstanceList.find(c => c.id === row.channelId)
        if (ch) return this.channelTypeName(ch.channelType) + ' · ' + ch.channelName
      }
      return this.channelTypeName(row.channelType)
    },
    channelTypeName(t) {
      const o = this.channelTypeOptions.find(x => x.value === t)
      return o ? o.label : t
    },
    channelDotClass(t) {
      if (t === 'pushplus' || t === 'serverchan') return 'dot-push'
      if (t === 'aliyun_sms' || t === 'tencent_sms' || t === 'sms') return 'dot-sms'
      if (t === 'wechat' || t === 'wechat_work' || t === 'wechat_app') return 'dot-wx'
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
    },
    channelTagType(t) {
      if (t === 'pushplus' || t === 'serverchan') return 'warning'
      if (t === 'aliyun_sms' || t === 'tencent_sms' || t === 'sms') return 'danger'
      return 'success'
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
.tpl-meta {
  font-size: 12px;
  color: #98A1B0;
  margin-top: 3px;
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
.wechat-scene { margin-bottom: 0; }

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
