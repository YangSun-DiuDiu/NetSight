<template>
  <div class="app-container">
    <!-- 搜索区 -->
    <el-form :model="queryParams" ref="queryForm" :inline="true" v-show="showSearch">
      <el-form-item label="业务类型" prop="eventType">
        <el-select v-model="queryParams.eventType" placeholder="业务类型" clearable size="small" style="width: 150px">
          <el-option v-for="(label, code) in bizTypeOptions" :key="code" :label="label" :value="code" />
        </el-select>
      </el-form-item>
      <el-form-item label="场景码" prop="sceneCode">
        <el-input v-model="queryParams.sceneCode" placeholder="如 OPS_ALERT_TRIGGERED" clearable size="small" style="width: 200px" @keyup.enter.native="handleQuery" />
      </el-form-item>
      <el-form-item label="接收人" prop="receiver">
        <el-input v-model="queryParams.receiver" placeholder="手机号/OpenID（支持模糊）" clearable size="small" style="width: 190px" @keyup.enter.native="handleQuery" />
      </el-form-item>
      <el-form-item label="平台状态" prop="platformStatus">
        <el-select v-model="queryParams.platformStatus" placeholder="全部" clearable size="small" style="width: 130px">
          <el-option label="SUCCESS" value="SUCCESS" />
          <el-option label="ACCEPTED" value="ACCEPTED" />
          <el-option label="FAILED_RETRYABLE" value="FAILED_RETRYABLE" />
        </el-select>
      </el-form-item>
      <el-form-item label="结果" prop="success">
        <el-select v-model="queryParams.success" placeholder="发送结果" clearable size="small" style="width: 110px">
          <el-option label="成功" :value="1" />
          <el-option label="失败" :value="0" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="isSuperAdmin" label="租户" prop="tenantId">
        <el-select v-model="queryParams.tenantId" placeholder="全部租户" clearable size="small" style="width: 170px">
          <el-option v-for="t in tenantOptions" :key="t.id" :label="t.tenantName" :value="t.id" />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button type="primary" icon="el-icon-search" size="mini" @click="handleQuery">搜索</el-button>
        <el-button icon="el-icon-refresh" size="mini" @click="resetQuery">重置</el-button>
      </el-form-item>
    </el-form>

    <div class="page-tip">一行对应一个接收人；SUCCESS 仅表示平台网关已受理，最终送达以运营商回执为准。</div>

    <!-- 日志列表 -->
    <el-table border v-loading="loading" :data="logList">
      <el-table-column label="ID" prop="id" width="70" align="center" />
      <el-table-column label="事件ID" prop="eventId" width="80" align="center">
        <template slot-scope="scope">{{ scope.row.eventId || '-' }}</template>
      </el-table-column>
      <el-table-column label="业务类型" width="120" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="bizTagType(scope.row.bizType || scope.row.eventType)">{{ bizTypeText(scope.row) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="场景码" prop="sceneCode" width="190" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ scope.row.sceneCode || '-' }}</template>
      </el-table-column>
      <el-table-column v-if="isSuperAdmin" label="所属租户" width="140" align="center">
        <template slot-scope="scope">
          <div class="tenant-cell">
            <div class="tenant-name">{{ tenantLabel(scope.row.tenantId) }}</div>
            <div class="tenant-id">ID:{{ scope.row.tenantId }}</div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="接收人" min-width="150" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ scope.row.receiver || receiversText(scope.row.receiversJson) }}</template>
      </el-table-column>
      <el-table-column label="平台状态" width="150" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="platformTagType(scope.row.platformStatus)">{{ scope.row.platformStatus || '-' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="结果" width="80" align="center">
        <template slot-scope="scope">
          <el-tag size="mini" :type="scope.row.success === 1 ? 'success' : 'danger'">{{ scope.row.success === 1 ? '成功' : '失败' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="错误码" prop="errorCode" width="110" align="center">
        <template slot-scope="scope">{{ scope.row.errorCode || '-' }}</template>
      </el-table-column>
      <el-table-column label="错误信息" prop="errorMsg" min-width="180" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ scope.row.errorMsg || '-' }}</template>
      </el-table-column>
      <el-table-column label="匹配规则" prop="ruleName" min-width="120" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ scope.row.ruleName || '-' }}</template>
      </el-table-column>
      <el-table-column label="平台消息ID" prop="platformMessageId" width="180" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ scope.row.platformMessageId || '-' }}</template>
      </el-table-column>
      <el-table-column label="第三方ID" prop="thirdPartyMsgId" width="160" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ scope.row.thirdPartyMsgId || '-' }}</template>
      </el-table-column>
      <el-table-column label="HTTP" prop="httpStatus" width="70" align="center">
        <template slot-scope="scope">{{ scope.row.httpStatus || '-' }}</template>
      </el-table-column>
      <el-table-column label="重试" width="70" align="center">
        <template slot-scope="scope">{{ scope.row.retryCount || 0 }}</template>
      </el-table-column>
      <el-table-column label="耗时" width="80" align="center">
        <template slot-scope="scope">{{ scope.row.costTime || 0 }} ms</template>
      </el-table-column>
      <el-table-column label="发送时间" prop="createTime" width="160" align="center" />
      <el-table-column label="操作" width="90" align="center">
        <template slot-scope="scope">
          <el-button type="text" size="mini" icon="el-icon-view" @click="showDetail(scope.row)">详情</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <pagination v-show="total > 0" :total="total" :page.sync="queryParams.pageNum" :limit.sync="queryParams.pageSize" @pagination="getList" />

    <!-- 明细弹窗：幂等键、请求/响应快照 -->
    <el-dialog title="发送明细" :visible.sync="detailOpen" width="760px" append-to-body>
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="业务类型">{{ bizTypeText(detail) }}</el-descriptions-item>
        <el-descriptions-item label="场景码">{{ detail.sceneCode || '-' }}</el-descriptions-item>
        <el-descriptions-item label="幂等键 bizId">{{ detail.bizId || '-' }}</el-descriptions-item>
        <el-descriptions-item label="接收类型">{{ detail.receiveType || '-' }}</el-descriptions-item>
        <el-descriptions-item label="平台状态">{{ detail.platformStatus || '-' }}</el-descriptions-item>
        <el-descriptions-item label="错误码">{{ detail.errorCode || '-' }}</el-descriptions-item>
        <el-descriptions-item label="平台消息ID" :span="2">{{ detail.platformMessageId || '-' }}</el-descriptions-item>
        <el-descriptions-item label="错误信息" :span="2">{{ detail.errorMsg || '-' }}</el-descriptions-item>
      </el-descriptions>
      <div class="detail-block">
        <div class="detail-title">请求快照（已脱敏）</div>
        <pre class="detail-pre">{{ prettyJson(detail.requestJson) }}</pre>
      </div>
      <div class="detail-block">
        <div class="detail-title">响应快照</div>
        <pre class="detail-pre">{{ prettyJson(detail.responseJson) }}</pre>
      </div>
      <div slot="footer">
        <el-button @click="detailOpen = false">关 闭</el-button>
      </div>
    </el-dialog>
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
      detailOpen: false,
      detail: {},
      queryParams: {
        pageNum: 1,
        pageSize: 10,
        eventType: undefined,
        sceneCode: undefined,
        receiver: undefined,
        platformStatus: undefined,
        success: undefined,
        tenantId: undefined
      },
      // v1.6.0 起业务类型（biz_type）与场景一一对应；历史事件类型（event_type）保留展示
      bizTypeOptions: {
        device_offline: '设备离线',
        order_dispatch: '工单派单',
        login_code: '登录验证码',
        inspection_notice: '巡检任务通知',
        gateway_offline: '网关离线(旧)',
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
      if (code === 'order_dispatch' || code === 'inspection_notice' || code === 'inspection_dispatch') return 'warning'
      if (code === 'login_code') return 'success'
      return 'info'
    },
    platformTagType(status) {
      if (status === 'SUCCESS') return 'success'
      if (status === 'ACCEPTED') return 'warning'
      if (status === 'FAILED_RETRYABLE') return 'danger'
      return 'info'
    },
    prettyJson(json) {
      if (!json) return '-'
      try { return JSON.stringify(JSON.parse(json), null, 2) } catch (e) { return json }
    },
    showDetail(row) {
      this.detail = row || {}
      this.detailOpen = true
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
.page-tip {
  font-size: 12px;
  color: #909399;
  margin-bottom: 10px;
}
.detail-block {
  margin-top: 12px;
}
.detail-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 6px;
}
.detail-pre {
  margin: 0;
  padding: 10px;
  max-height: 240px;
  overflow: auto;
  background: #f5f7fa;
  border-radius: 4px;
  font-size: 12px;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
