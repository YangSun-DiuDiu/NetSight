<template>
  <div class="app-container">
    <!-- 搜索区 -->
    <el-form :model="queryParams" ref="queryForm" :inline="true" v-show="showSearch">
      <el-form-item label="业务类型" prop="eventType">
        <el-input v-model="queryParams.eventType" placeholder="业务/事件类型" clearable size="small" style="width: 160px" @keyup.enter.native="handleQuery" />
      </el-form-item>
      <el-form-item label="通道" prop="channelType">
        <el-select v-model="queryParams.channelType" placeholder="通知通道" clearable size="small" style="width: 140px">
          <el-option v-for="t in channelTypeOptions" :key="t.value" :label="t.label" :value="t.value" />
        </el-select>
      </el-form-item>
      <el-form-item label="结果" prop="success">
        <el-select v-model="queryParams.success" placeholder="发送结果" clearable size="small" style="width: 120px">
          <el-option label="成功" :value="1" />
          <el-option label="失败" :value="0" />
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

    <!-- 日志列表 -->
    <el-table border v-loading="loading" :data="logList">
      <el-table-column type="expand" width="40">
        <template slot-scope="scope">
          <div class="recipient-detail">
            <el-table v-if="parseRecipients(scope.row.recipientResultsJson).length" :data="parseRecipients(scope.row.recipientResultsJson)" size="mini" border>
              <el-table-column prop="receiver" label="接收人" min-width="140" />
              <el-table-column label="结果" width="80" align="center">
                <template slot-scope="s">
                  <el-tag size="mini" :type="s.row.success ? 'success' : (s.row.skipped ? 'info' : 'danger')">
                    {{ s.row.success ? '成功' : (s.row.skipped ? '跳过' : '失败') }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="errcode" label="错误码" width="90" align="center" />
              <el-table-column prop="errmsg" label="错误信息" min-width="180" show-overflow-tooltip />
              <el-table-column prop="retryCount" label="重试次数" width="90" align="center" />
              <el-table-column prop="skipReason" label="跳过原因" width="120" align="center" />
            </el-table>
            <span v-else class="recipient-empty">无逐人发送明细</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="ID" prop="id" width="70" align="center" />
      <el-table-column label="事件ID" prop="eventId" width="70" align="center">
        <template slot-scope="scope">{{ scope.row.eventId || '-' }}</template>
      </el-table-column>
      <el-table-column label="业务类型" width="140" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="bizTagType(scope.row.bizType || scope.row.eventType)">{{ bizTypeText(scope.row) }}</el-tag>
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
      <el-table-column label="匹配规则" prop="ruleName" min-width="130" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ scope.row.ruleName || '-' }}</template>
      </el-table-column>
      <el-table-column label="通道" min-width="140" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="channelTagType(scope.row.channelType)">{{ channelTypeName(scope.row.channelType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="微信模板ID" prop="templateId" width="200" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ scope.row.templateId || '-' }}</template>
      </el-table-column>
      <el-table-column label="接收人" min-width="150" show-overflow-tooltip align="center"><template slot-scope="scope">{{ receiversText(scope.row.receiversJson) }}</template></el-table-column>
      <el-table-column label="发送内容" prop="content" min-width="180" show-overflow-tooltip  align="center"/>
      <el-table-column label="结果" width="90" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="scope.row.success === 1 ? 'success' : (isPartial(scope.row) ? 'warning' : 'danger')">
            {{ scope.row.success === 1 ? '成功' : (isPartial(scope.row) ? '部分成功' : '失败') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="第三方ID" prop="thirdPartyMsgId" width="140" show-overflow-tooltip  align="center"/>
      <el-table-column label="耗时" width="80" align="center">
        <template slot-scope="scope">{{ scope.row.costTime || 0 }} ms</template>
      </el-table-column>
      <el-table-column label="发送时间" prop="createTime" width="160" align="center" />
    </el-table>

    <!-- 分页 -->
    <pagination v-show="total > 0" :total="total" :page.sync="queryParams.pageNum" :limit.sync="queryParams.pageSize" @pagination="getList" />
  </div>
</template>

<script>
import { listLog } from '@/api/alert/log'
import Pagination from '@/components/Pagination'
import tenantColumn from '@/mixins/tenantColumn'

export default {
  name: 'AlertLog',
  components: { Pagination },
  mixins: [tenantColumn],
  data() {
    return {
      loading: false,
      showSearch: true,
      logList: [],
      total: 0,
      queryParams: {
        pageNum: 1,
        pageSize: 10,
        eventType: undefined,
        channelType: undefined,
        success: undefined,
        tenantId: undefined
      },
      channelTypeOptions: [
        { value: 'aliyun_sms', label: '阿里云短信' },
        { value: 'wechat', label: '微信公众号' },
        { value: 'pushplus', label: 'PushPlus 推送' },
        { value: 'none', label: '未绑定渠道' }
      ],
      // v6 业务类型（biz_type）与历史事件类型（event_type）中文映射；
      // 新日志写 biz_type，历史日志写 event_type，列展示时 biz_type 优先、event_type 兜底。
      bizTypeOptions: {
        device_offline: '设备离线',
        gateway_offline: '网关离线',
        order_dispatch: '工单派单',
        login_code: '登录验证码',
        device_recovered: '设备恢复(旧)',
        device_line_abnormal: '外线异常(旧)',
        inspection_dispatch: '点检派单(旧)',
        manual_notify: '手动通知(旧)',
        manual_test: '手动测试(旧)',
        stock_low: '库存不足(旧)'
      }
    }
  },
  created() {
    this.getList()
  },
  methods: {
    parseRecipients(json) {
      if (!json) return []
      try {
        const arr = JSON.parse(json)
        return Array.isArray(arr) ? arr : []
      } catch (e) {
        return []
      }
    },
    isPartial(row) {
      const arr = this.parseRecipients(row.recipientResultsJson)
      if (!arr.length) return false
      return arr.some(x => x.success) && arr.some(x => !x.success)
    },
    receiversText(json) {
      if (!json) return '-'
      try {
        const arr = JSON.parse(json)
        if (Array.isArray(arr)) return arr.length ? arr.join('、') : '-'
        if (typeof arr === 'object' && arr) return arr.receivers ? arr.receivers.join('、') : json
        return String(arr)
      } catch (e) { return json }
    },
    bizTypeText(row) {
      const code = row.bizType || row.eventType
      if (!code) return '-'
      return this.bizTypeOptions[code] || code
    },
    bizTagType(code) {
      if (code === 'device_offline' || code === 'gateway_offline') return 'danger'
      if (code === 'order_dispatch' || code === 'inspection_dispatch') return 'warning'
      if (code === 'login_code') return 'success'
      return 'info'
    },
    channelTypeName(t) {
      const o = this.channelTypeOptions.find(x => x.value === t)
      if (o) return o.label
      // 已下线渠道的历史日志：显示中文名而非原始码（sms 为旧通用短信通道，现网历史行约 1460 条）
      const legacy = {
        sms: '短信（旧通用）(已停用)',
        tencent_sms: '腾讯云短信(已停用)', dingtalk: '钉钉(已停用)',
        wechat_work: '企业微信群(已停用)', wechat_app: '企业微信应用(已停用)',
        feishu: '飞书(已停用)', serverchan: 'Server酱(已停用)',
        email: '邮件(已停用)', webhook: 'Webhook(已停用)'
      }
      return legacy[t] || t
    },
    channelTagType(t) {
      if (t === 'pushplus') return 'warning'
      if (t === 'aliyun_sms' || t === 'sms') return 'danger'
      if (t === 'wechat') return 'success'
      return 'info'
    },
    getList() {
      this.loading = true
      listLog(this.queryParams).then(response => {
        this.logList = response.rows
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
    }
  }
}
</script>

<style scoped>
.recipient-detail {
  padding: 8px 24px;
}
.recipient-empty {
  color: #909399;
  font-size: 12px;
}
</style>
