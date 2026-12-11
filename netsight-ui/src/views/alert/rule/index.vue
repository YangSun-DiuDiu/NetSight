<template>
  <div class="app-container">
    <!-- 搜索区 -->
    <el-form :model="queryParams" ref="queryForm" :inline="true" v-show="showSearch">
      <el-form-item label="规则名称" prop="ruleName">
        <el-input v-model="queryParams.ruleName" placeholder="请输入规则名称" clearable size="small" style="width: 180px" @keyup.enter.native="handleQuery" />
      </el-form-item>
      <el-form-item label="事件类型" prop="eventType">
        <el-select v-model="queryParams.eventType" placeholder="事件类型" clearable size="small" style="width: 160px">
          <el-option v-for="dict in eventTypeOptions" :key="dict.value" :label="dict.label" :value="dict.value" />
        </el-select>
      </el-form-item>
      <el-form-item label="状态" prop="enabled">
        <el-select v-model="queryParams.enabled" placeholder="启用状态" clearable size="small" style="width: 110px">
          <el-option label="启用" :value="1" />
          <el-option label="停用" :value="0" />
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
        <el-button v-hasPermi="['alert:rule:add']" type="primary" plain icon="el-icon-plus" size="mini" @click="handleAdd">新增规则</el-button>
      </el-col>
    </el-row>

    <!-- 规则列表 -->
    <el-table border v-loading="loading" :data="ruleList">
      <el-table-column label="规则名称" prop="ruleName" min-width="150"  align="center"/>
      <el-table-column v-if="isSuperAdmin" label="所属租户" width="150" align="center">
        <template slot-scope="scope">
          <div class="tenant-cell">
            <div class="tenant-name">{{ tenantLabel(scope.row.tenantId) }}</div>
            <div class="tenant-id">ID:{{ scope.row.tenantId }}</div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="事件类型" width="120" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="eventTypeTag(scope.row.eventType)">{{ eventTypeText(scope.row.eventType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="绑定模板" min-width="200" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ templateText(scope.row.templateId) }}</template>
      </el-table-column>
      <el-table-column label="接收人" min-width="150" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ contactIdsText(scope.row.receiverStrategyJson) }}</template>
      </el-table-column>
      <el-table-column label="启用" width="80" align="center">
        <template slot-scope="scope">
          <el-switch v-model="scope.row.enabled" :active-value="1" :inactive-value="0" @change="handleEnabledChange(scope.row)" />
        </template>
      </el-table-column>
      <el-table-column label="操作" align="center" width="140" class-name="small-padding fixed-width">
        <template slot-scope="scope">
          <el-button v-hasPermi="['alert:rule:edit']" type="text" size="mini" icon="el-icon-edit" @click="handleUpdate(scope.row)">修改</el-button>
          <el-button v-hasPermi="['alert:rule:remove']" type="text" size="mini" icon="el-icon-delete" class="el-button--text-danger" @click="handleDelete(scope.row)" style="color:#f56c6c">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <pagination v-show="total > 0" :total="total" :page.sync="queryParams.pageNum" :limit.sync="queryParams.pageSize" @pagination="getList" />

    <!-- 新增/修改弹窗 -->
    <el-dialog :title="ruleForm.id ? '修改通知规则' : '新增通知规则'" :visible.sync="open" width="620px" append-to-body :close-on-click-modal="false">
      <el-form ref="ruleForm" :model="ruleForm" :rules="ruleRules" label-width="100px">
        <el-row :gutter="10">
          <el-col :span="12">
            <el-form-item label="规则名称" prop="ruleName">
              <el-input v-model="ruleForm.ruleName" placeholder="如：设备离线高危告警" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="事件类型" prop="eventType">
              <el-select v-model="ruleForm.eventType" disabled style="width: 100%">
                <el-option label="设备离线（含网关离线）" value="device_offline" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="绑定模板" prop="templateId">
          <el-select v-model="ruleForm.templateId" placeholder="请选择已绑定渠道实例的启用模板" filterable style="width: 100%">
            <el-option v-for="t in templateList" :key="t.id"
              :label="t.templateName + '（' + channelFamilyText(t.channelType) + ' / ' + channelName(t.channelId) + '）'"
              :value="t.id" />
          </el-select>
          <div class="tip-text">一个规则绑定一个模板，模板决定渠道实例与消息内容；更换渠道请修改模板的绑定渠道。</div>
        </el-form-item>
        <el-form-item label="接收人" prop="contactIds">
          <el-select v-model="ruleForm.contactIds" multiple filterable placeholder="选择通知联系人（短信/公众号按此发送）" style="width: 100%">
            <el-option v-for="c in contactOptions" :key="c.id" :label="c.name + '（' + (c.mobile || '未填手机号') + '）'" :value="c.id" />
          </el-select>
          <div class="tip-text">选择通知联系人；留空时不发送（仅记录事件）。</div>
        </el-form-item>
        <el-form-item label="是否启用" prop="enabled">
          <el-radio-group v-model="ruleForm.enabled">
            <el-radio :label="1">启用</el-radio>
            <el-radio :label="0">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <div slot="footer" class="dialog-footer">
        <el-button type="primary" :loading="submitLoading" @click="submitForm">确 定</el-button>
        <el-button @click="open = false">取 消</el-button>
      </div>
    </el-dialog>
  </div>
</template>

<script>
import { listRule, addRule, updateRule, delRule } from '@/api/alert/rule'
import { listTemplate } from '@/api/alert/template'
import { contactOptions } from '@/api/alert/contact'
import { channelOptions } from '@/api/alert/channel'
import Pagination from '@/components/Pagination'
import tenantColumn from '@/mixins/tenantColumn'

export default {
  name: 'AlertRule',
  components: { Pagination },
  mixins: [tenantColumn],
  data() {
    return {
      loading: false,
      showSearch: true,
      ruleList: [],
      total: 0,
      queryParams: {
        pageNum: 1,
        pageSize: 10,
        ruleName: undefined,
        eventType: undefined,
        enabled: undefined,
        tenantId: undefined
      },
      eventTypeOptions: [
        { value: 'device_offline', label: '设备离线（含网关离线）' }
      ],
      templateList: [],
      channelList: [],
      contactOptions: [],
      open: false,
      submitLoading: false,
      ruleForm: {
        id: undefined,
        ruleName: '',
        eventType: 'device_offline',
        templateId: undefined,
        receiverStrategyJson: '',
        enabled: 1,
        contactIds: []
      },
      ruleRules: {
        ruleName: [{ required: true, message: '规则名称不能为空', trigger: 'blur' }],
        eventType: [{ required: true, message: '请选择事件类型', trigger: 'change' }],
        templateId: [{ required: true, message: '请选择绑定模板', trigger: 'change' }]
      }
    }
  },
  created() {
    this.getList()
    this.loadTemplates()
    this.loadContacts()
    this.loadChannels()
  },
  methods: {
    getList() {
      this.loading = true
      listRule(this.queryParams).then(response => {
        this.ruleList = response.rows
        this.total = response.total
        this.loading = false
      }).catch(() => { this.loading = false })
    },
    loadTemplates() {
      // 后端 GET /alert/template/list 仅接收 pageNum/pageSize/templateName/channelType/tenantId，
      // 不接收 templateCode/enabled（传了会被忽略），故拉取后在前端过滤：
      // 仅 device_offline 业务、启用中、且已绑定渠道实例的模板（D1：模板必须 1:1 绑渠道）
      listTemplate({ pageNum: 1, pageSize: 200 }).then(res => {
        this.templateList = (res.rows || []).filter(t =>
          t.templateCode === 'device_offline' &&
          t.enabled === 1 &&
          t.channelId != null
        )
      })
    },
    loadChannels() {
      channelOptions().then(list => {
        this.channelList = list || []
      })
    },
    channelFamilyText(type) {
      // 模板 channelType 存族类型 sms/wechat/pushplus（spec 3.2）；兼容历史实例类型 aliyun_sms
      return { sms: '短信', aliyun_sms: '短信', wechat: '微信', pushplus: 'PushPlus' }[type] || (type || '未知渠道')
    },
    channelName(channelId) {
      const c = this.channelList.find(x => x.id === channelId)
      return c ? c.channelName : ('渠道#' + channelId)
    },
    templateText(templateId) {
      if (templateId == null) return '-'
      const t = this.templateList.find(x => x.id === templateId)
      return t ? t.templateName : ('模板#' + templateId)
    },
    loadContacts() {
      contactOptions().then(list => {
        this.contactOptions = list || []
      })
    },
    handleQuery() {
      this.queryParams.pageNum = 1
      this.getList()
    },
    resetQuery() {
      this.resetForm('queryForm')
      this.handleQuery()
    },
    handleAdd() {
      this.reset()
      this.open = true
      this.$nextTick(() => this.$refs.ruleForm && this.$refs.ruleForm.clearValidate())
    },
    handleUpdate(row) {
      this.reset()
      this.ruleForm.id = row.id
      this.ruleForm.ruleName = row.ruleName
      this.ruleForm.eventType = 'device_offline'
      this.ruleForm.templateId = row.templateId
      this.ruleForm.enabled = row.enabled
      this.ruleForm.contactIds = this.contactIds(row.receiverStrategyJson)
      this.open = true
      this.$nextTick(() => this.$refs.ruleForm && this.$refs.ruleForm.clearValidate())
    },
    reset() {
      this.ruleForm = {
        id: undefined, ruleName: '', eventType: 'device_offline', templateId: undefined,
        receiverStrategyJson: '', enabled: 1, contactIds: []
      }
    },
    submitForm() {
      this.$refs.ruleForm.validate(valid => {
        if (!valid) return
        const payload = {
          id: this.ruleForm.id,
          ruleName: this.ruleForm.ruleName,
          eventType: 'device_offline',
          templateId: this.ruleForm.templateId,
          receiverStrategyJson: JSON.stringify({
            type: 'fixed',
            contactIds: this.ruleForm.contactIds || []
          }),
          enabled: this.ruleForm.enabled
        }
        this.submitLoading = true
        const request = this.ruleForm.id ? updateRule(payload) : addRule(payload)
        request.then(() => {
          this.$modal.msgSuccess(this.ruleForm.id ? '修改成功' : '新增成功')
          this.open = false
          this.getList()
        }).finally(() => { this.submitLoading = false })
      })
    },
    handleEnabledChange(row) {
      updateRule(row).then(() => {
        this.$modal.msgSuccess(row.enabled === 1 ? '已启用' : '已停用')
      }).catch(() => {
        row.enabled = row.enabled === 1 ? 0 : 1
      })
    },
    handleDelete(row) {
      this.$modal.confirm('确认删除规则「' + row.ruleName + '」吗？').then(() => {
        return delRule(row.id)
      }).then(() => {
        this.getList()
        this.$modal.msgSuccess('删除成功')
      }).catch(() => {})
    },
    contactIds(json) {
      const raw = json || ''
      try {
        const obj = JSON.parse(raw)
        if (Array.isArray(obj.contactIds)) return obj.contactIds
      } catch (e) { /* 历史非标准格式（键名无引号）走正则兼容 */ }
      // 兼容历史脏数据，如 {type: fixed, contactIds: [1]}
      const m = raw.match(/"?contactIds"?\s*:\s*\[([^\]]*)]/)
      if (!m) return []
      return m[1].split(',')
        .map(s => s.trim().replace(/^["']|["']$/g, ''))
        .filter(s => /^\d+$/.test(s))
        .map(Number)
    },
    contactIdsText(json) {
      const ids = this.contactIds(json)
      if (ids.length === 0) return '-'
      const names = ids.map(id => {
        const c = this.contactOptions.find(o => o.id === id)
        return c ? c.name : ('联系人#' + id)
      })
      return names.join('、')
    },
    eventTypeText(type) {
      const map = {
        device_offline: '设备离线',
        device_line_abnormal: '链路异常',
        device_recovered: '故障恢复',
        gateway_offline: '网关离线',
        gateway_recovered: '网关恢复',
        order_dispatch: '工单派发',
        stock_low: '库存预警',
        manual_notify: '手动通知'
      }
      return map[type] || type
    },
    eventTypeTag(type) {
      if (type === 'device_offline') return 'danger'
      if (type === 'device_line_abnormal') return 'warning'
      if (type === 'device_recovered') return 'success'
      if (type === 'gateway_offline') return 'danger'
      if (type === 'gateway_recovered') return 'success'
      return 'info'
    }
  }
}
</script>

<style scoped>
.mr-4 {
  margin-right: 4px;
}
.tip-text {
  font-size: 12px;
  color: #909399;
  line-height: 1.4;
  margin-top: 4px;
}
</style>
