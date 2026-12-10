<template>
  <div class="app-container">
    <!-- 搜索区 -->
    <el-form :model="queryParams" ref="queryForm" :inline="true" v-show="showSearch">
      <el-form-item label="事件类型" prop="eventType">
        <el-select v-model="queryParams.eventType" placeholder="事件类型" clearable size="small" style="width: 180px">
          <el-option v-for="dict in eventTypeOptions" :key="dict.value" :label="dict.label" :value="dict.value" />
        </el-select>
      </el-form-item>
      <el-form-item label="级别" prop="severity">
        <el-select v-model="queryParams.severity" placeholder="级别" clearable size="small" style="width: 120px">
          <el-option label="高危" value="critical" />
          <el-option label="一般" value="warning" />
          <el-option label="已恢复" value="resolved" />
          <el-option label="信息" value="info" />
        </el-select>
      </el-form-item>
      <el-form-item label="状态" prop="status">
        <el-select v-model="queryParams.status" placeholder="处理状态" clearable size="small" style="width: 120px">
          <el-option label="待处理" value="pending" />
          <el-option label="处理中" value="processing" />
          <el-option label="已发送" value="sent" />
          <el-option label="部分失败" value="part_failed" />
          <el-option label="失败" value="failed" />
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

    <!-- 事件列表 -->
    <el-table border v-loading="loading" :data="eventList">
      <el-table-column label="ID" prop="id" width="70" align="center" />
      <el-table-column v-if="isSuperAdmin" label="所属租户" width="150" align="center">
        <template slot-scope="scope">
          <div class="tenant-cell">
            <div class="tenant-name">{{ tenantLabel(scope.row.tenantId) }}</div>
            <div class="tenant-id">ID:{{ scope.row.tenantId }}</div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="事件类型" width="140" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="eventTypeTag(scope.row.eventType)">{{ eventTypeText(scope.row.eventType) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="级别" width="80" align="center">
        <template slot-scope="scope">
          <span class="sev-badge" :style="{ background: severityColor(scope.row.severity) }">
            {{ severityText(scope.row.severity) }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="设备" min-width="150" align="center">
        <template slot-scope="scope">{{ scope.row.deviceName }} <span class="el-text-muted" v-if="scope.row.deviceIp">({{ scope.row.deviceIp }})</span></template>
      </el-table-column>
      <el-table-column label="设备位置" prop="location" min-width="120" show-overflow-tooltip  align="center"/>
      <el-table-column label="匹配规则" prop="ruleName" min-width="130" show-overflow-tooltip align="center">
        <template slot-scope="scope">
          <span v-if="scope.row.ruleName">{{ scope.row.ruleName }}</span>
          <span v-else class="el-text-muted">-</span>
        </template>
      </el-table-column>
      <el-table-column label="发送" width="90" align="center">
        <template slot-scope="scope">
          <el-tag v-if="scope.row.logCount > 0" size="mini" type="info">{{ scope.row.logCount }} 条</el-tag>
          <span v-else class="el-text-muted">-</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="statusTag(scope.row.status)">{{ statusText(scope.row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="发生时间" prop="createTime" width="160" align="center" />
      <el-table-column label="操作" align="center" width="110" class-name="small-padding fixed-width" fixed="right">
        <template slot-scope="scope">
          <el-button type="text" size="mini" icon="el-icon-view" @click="handleDetail(scope.row)">详情</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <pagination v-show="total > 0" :total="total" :page.sync="queryParams.pageNum" :limit.sync="queryParams.pageSize" @pagination="getList" />

    <!-- 事件详情弹窗 -->
    <el-dialog title="事件详情" :visible.sync="detailOpen" width="620px" append-to-body :close-on-click-modal="false">
      <el-descriptions :column="2" border size="mini" v-if="detailRow">
        <el-descriptions-item label="事件ID">{{ detailRow.id }}</el-descriptions-item>
        <el-descriptions-item label="事件类型">{{ eventTypeText(detailRow.eventType) }}</el-descriptions-item>
        <el-descriptions-item label="级别">{{ severityText(detailRow.severity) }}</el-descriptions-item>
        <el-descriptions-item label="来源">{{ sourceText(detailRow.eventSource) }}</el-descriptions-item>
        <el-descriptions-item label="设备">{{ detailRow.deviceName }}（{{ detailRow.deviceIp }}）</el-descriptions-item>
        <el-descriptions-item label="设备类型">{{ detailRow.deviceType || '-' }}</el-descriptions-item>
        <el-descriptions-item label="位置" :span="2">{{ detailRow.location || '-' }}</el-descriptions-item>
        <el-descriptions-item label="业务ID" :span="2">{{ detailRow.bizId || '-' }}</el-descriptions-item>
        <el-descriptions-item label="匹配规则" :span="2">{{ detailRow.ruleName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="状态" :span="2">{{ statusText(detailRow.status) }}</el-descriptions-item>
        <el-descriptions-item label="发生时间" :span="2">{{ detailRow.createTime }}</el-descriptions-item>
        <el-descriptions-item label="通知内容" :span="2">
          <pre class="detail-content">{{ detailRow.content || '-' }}</pre>
        </el-descriptions-item>
      </el-descriptions>
    </el-dialog>
  </div>
</template>

<script>
import { listEvent } from '@/api/alert/event'
import Pagination from '@/components/Pagination'
import tenantColumn from '@/mixins/tenantColumn'

export default {
  name: 'AlertEvent',
  components: { Pagination },
  mixins: [tenantColumn],
  data() {
    return {
      loading: false,
      showSearch: true,
      eventList: [],
      total: 0,
      queryParams: {
        pageNum: 1,
        pageSize: 10,
        eventType: undefined,
        severity: undefined,
        status: undefined,
        tenantId: undefined
      },
      eventTypeOptions: [
        { value: 'device_offline', label: '设备离线' },
        { value: 'gateway_offline', label: '网关离线' },
        { value: 'device_recovered', label: '故障恢复' },
        { value: 'gateway_recovered', label: '网关恢复' }
      ],
      detailOpen: false,
      detailRow: null
    }
  },
  created() {
    this.getList()
  },
  methods: {
    getList() {
      this.loading = true
      listEvent(this.queryParams).then(response => {
        this.eventList = response.rows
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
    handleDetail(row) {
      this.detailRow = row
      this.detailOpen = true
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
    },
    severityText(sev) {
      return { critical: '高危', warning: '一般', resolved: '已恢复', info: '信息' }[sev] || sev
    },
    severityColor(sev) {
      return { critical: '#f56c6c', warning: '#e6a23c', resolved: '#67c23a', info: '#409eff' }[sev] || '#909399'
    },
    statusText(status) {
      return { pending: '待处理', processing: '处理中', sent: '已发送', part_failed: '部分失败', failed: '失败' }[status] || status
    },
    statusTag(status) {
      return { sent: 'success', processing: 'primary', part_failed: 'warning', failed: 'danger', pending: 'info' }[status] || 'info'
    },
    sourceText(src) {
      return { alertmanager: '自动告警', manual: '手动发送', system: '系统' }[src] || src
    }
  }
}
</script>

<style scoped>
.sev-badge {
  display: inline-block;
  min-width: 46px;
  padding: 2px 8px;
  border-radius: 3px;
  color: #fff;
  font-size: 12px;
}
.detail-content {
  white-space: pre-wrap;
  word-break: break-all;
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: #606266;
}
</style>
