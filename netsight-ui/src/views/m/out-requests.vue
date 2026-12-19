<template>
  <div class="m-out-requests linear-theme">
    <van-nav-bar
      title="我的领料申请"
      left-arrow
      @click-left="$router.back()"
      class="light-navbar"
    />
    <van-pull-refresh v-model="refreshing" @refresh="loadData">
      <van-list
        v-model="loading"
        :finished="finished"
        finished-text="没有更多了"
        @load="onLoad"
      >
        <div
          v-for="(o, idx) in list"
          :key="o.id"
          class="req-card m-card"
          :style="{ '--i': Math.min(idx, 8) }"
        >
          <div class="card-header">
            <div class="req-head-left">
              <span class="icon-bubble bubble-sky sm"><van-icon name="logistics" size="16" /></span>
              <span class="req-biz">{{ o.bizId }}</span>
            </div>
            <van-tag :type="outStatusType(o.approvalStatus)">{{ outStatusText(o.approvalStatus) }}</van-tag>
          </div>
          <div class="card-body">
            <div class="row"><span class="label">关联工单</span><span class="value">{{ o.orderNo || '-' }}</span></div>
            <div class="row"><span class="label">领用备件</span><span class="value">{{ outItemsText(o.items) || '-' }}</span></div>
            <div class="row" v-if="o.remark"><span class="label">备注说明</span><span class="value">{{ o.remark }}</span></div>
          </div>
          <div class="card-foot">
            <span class="foot-time"><van-icon name="clock-o" size="13" /> 发起于 {{ o.createTime || '-' }}</span>
          </div>
          <div class="card-actions" v-if="o.approvalStatus === 'rejected'">
            <van-button
              size="small"
              plain
              type="primary"
              :loading="resubmittingBiz === o.bizId"
              @click="resubmit(o.bizId)"
            >重新提交</van-button>
          </div>
          <div class="card-actions" v-if="o.approvalStatus === 'processing'">
            <span class="hint"><van-icon name="info-o" size="13" /> 审批中，可前往【统一待办】跟踪</span>
          </div>
        </div>
        <van-empty v-if="!loading && list.length === 0" description="暂无领料申请" />
      </van-list>
    </van-pull-refresh>
  </div>
</template>

<script>
import request from '@/utils/request'
import { Toast } from 'vant'

export default {
  name: 'MOutRequests',
  data() {
    return {
      list: [],
      loading: false,
      finished: false,
      refreshing: false,
      pageNum: 1,
      pageSize: 20,
      resubmittingBiz: ''
    }
  },
  created() {
    this.loadData()
  },
  methods: {
    loadData() {
      this.pageNum = 1
      this.list = []
      this.finished = false
      this.loading = false
      this.fetchList()
    },
    fetchList() {
      this.loading = true
      request.get('/spare/out/mine').then(res => {
        const rows = res.data || []
        this.list = rows
        this.finished = true
        this.loading = false
        this.refreshing = false
      }).catch(() => {
        this.loading = false
        this.refreshing = false
        this.finished = true
      })
    },
    onLoad() {
      this.fetchList()
    },
    resubmit(bizId) {
      this.resubmittingBiz = bizId
      request.post('/spare/out/resubmit', { bizId: bizId }).then(() => {
        this.resubmittingBiz = ''
        Toast('已重新提交，等待审批')
        this.loadData()
      }).catch(err => {
        this.resubmittingBiz = ''
        Toast((err && err.msg) || '重新提交失败')
      })
    },
    outItemsText(items) {
      if (!items) return ''
      try {
        const arr = JSON.parse(items)
        return arr.map(i => (i.partName || i.partId) + ' x' + i.quantity).join('，')
      } catch (e) {
        return items
      }
    },
    outStatusText(status) {
      const map = { processing: '审批中', approved: '已通过', rejected: '已驳回', canceled: '已撤销' }
      return map[status] || status
    },
    outStatusType(status) {
      const map = { processing: 'warning', approved: 'success', rejected: 'danger', canceled: 'default' }
      return map[status] || 'default'
    }
  }
}
</script>

<style scoped>
.linear-theme {
  min-height: 100vh;
  background: var(--canvas);
}

::v-deep .light-navbar {
  background: var(--surface);
  color: var(--ink);
  border-bottom: 1px solid var(--hairline);
}
::v-deep .light-navbar .van-nav-bar__title {
  color: var(--ink);
  font-weight: 600;
  font-size: 16px;
}
::v-deep .light-navbar .van-icon {
  color: var(--primary) !important;
  font-size: 20px !important;
  padding: 6px;
}
::v-deep .light-navbar::after {
  background-color: transparent;
}

.req-card {
  margin: 10px 16px;
  padding: 14px 16px 12px;
}
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}
.req-head-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.req-biz {
  font-size: 14px;
  font-weight: 600;
  color: var(--ink);
  font-family: ui-monospace, 'SF Mono', Menlo, monospace;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.card-body {
  padding: 10px 12px;
  background: var(--surface-2);
  border-radius: 10px;
}
.card-body .row {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  font-size: 13.5px;
  color: var(--ink-muted);
  line-height: 1.85;
}
.label {
  color: var(--ink-subtle);
  flex-shrink: 0;
}
.value {
  text-align: right;
  word-break: break-all;
}
.card-foot {
  margin-top: 10px;
}
.foot-time {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: var(--ink-subtle);
}
.card-actions {
  margin-top: 10px;
  display: flex;
  justify-content: flex-end;
}
.hint {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 6px 10px;
  border-radius: 9px;
  background: var(--warn-soft);
  font-size: 12px;
  color: var(--warn);
  line-height: 1.4;
}
</style>
