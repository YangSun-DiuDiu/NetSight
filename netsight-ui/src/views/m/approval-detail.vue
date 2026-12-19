<template>
  <div class="m-approval-detail linear-theme">
    <van-nav-bar
      title="审批详情"
      left-arrow
      @click-left="$router.back()"
      class="light-navbar"
    />

    <div class="page-body" :class="{ 'with-action-bar': canApprove }">
      <van-loading v-if="loading" size="24" class="center-loading">加载中...</van-loading>

      <div v-else-if="error" class="error-box">
        <div>{{ error }}</div>
        <van-button size="small" type="primary" plain @click="loadDetail">重新加载</van-button>
      </div>

      <template v-else-if="detail && bill">
        <!-- 审批单信息 -->
        <div class="info-card m-card" :style="{ '--i': 0 }">
          <div class="card-top">
            <van-tag :type="bizTypeTag(bill.bizType)">{{ bizTypeText(bill.bizType) }}</van-tag>
            <van-tag :type="statusTag(detail.statusTag || detail.statusCode)">
              {{ detail.statusText || statusText(detail.statusCode) }}
            </van-tag>
          </div>
          <div class="detail-title">{{ bill.title || '审批事项' }}</div>
          <div class="info-row"><span class="label">业务单号</span><span>{{ bill.bizId || '—' }}</span></div>
          <div class="info-row"><span class="label">流程</span><span>{{ bill.flowName || bill.flowCode || '—' }}</span></div>
          <div class="info-row"><span class="label">发起人</span><span>{{ bill.applyUserName || '—' }}</span></div>
          <div class="info-row"><span class="label">当前节点</span><span>{{ bill.currentNode || '—' }}</span></div>
          <div class="info-row"><span class="label">提交时间</span><span>{{ fmtTime(bill.createTime) }}</span></div>
          <div class="info-row" v-if="bill.remark"><span class="label">备注</span><span>{{ bill.remark }}</span></div>
        </div>

        <!-- 点检任务明细 -->
        <div v-if="bizDetail && bizDetail.task" class="section-card m-card" :style="{ '--i': 1 }">
          <div class="section-title">点检任务明细</div>
          <div class="info-row"><span class="label">任务编号</span><span>{{ bizDetail.task.taskNo || '—' }}</span></div>
          <div class="info-row"><span class="label">计划</span><span>{{ bizDetail.task.planName || '—' }}</span></div>
          <div class="info-row"><span class="label">目标设备</span><span>{{ bizDetail.task.targetName || '—' }}</span></div>
          <div class="info-row"><span class="label">位置</span><span>{{ bizDetail.task.targetLocation || '—' }}</span></div>
          <div class="info-row"><span class="label">执行人</span><span>{{ bizDetail.task.assigneeName || '—' }}</span></div>
          <div class="info-row"><span class="label">计划日期</span><span>{{ bizDetail.task.planDate || '—' }}</span></div>
          <div class="info-row"><span class="label">执行轮次</span><span>{{ bizDetail.task.attemptNo || 1 }}</span></div>
          <div class="info-row"><span class="label">异常项</span><span>{{ bizDetail.task.abnormalCount || 0 }}</span></div>
          <div class="info-row"><span class="label">完成时间</span><span>{{ fmtTime(bizDetail.task.finishTime) }}</span></div>

          <div v-if="bizDetail.records && bizDetail.records.length" class="sub-title">点检项</div>
          <div v-for="(r, idx) in (bizDetail.records || [])" :key="idx" class="record-item">
            <div class="record-head">
              <span class="record-name">{{ r.itemName || '点检项' }}</span>
              <van-tag :type="r.result === 1 ? 'danger' : 'success'">{{ r.result === 1 ? '异常' : '正常' }}</van-tag>
            </div>
            <div v-if="r.textResult" class="record-line">结果：{{ r.textResult }}</div>
            <div v-if="r.remark" class="record-line">备注：{{ r.remark }}</div>
            <div v-if="r.orderNo" class="record-line">关联工单：{{ r.orderNo }}</div>
          </div>
        </div>

        <!-- 备件出/入库明细 -->
        <div v-if="bizDetail && bizDetail.items" class="section-card m-card" :style="{ '--i': 2 }">
          <div class="section-title">备件明细</div>
          <template v-if="bizDetail.request">
            <div class="info-row"><span class="label">申请单号</span><span>{{ bizDetail.request.bizId || '—' }}</span></div>
            <div class="info-row"><span class="label">关联工单</span><span>{{ bizDetail.request.orderNo || '—' }}</span></div>
            <div class="info-row"><span class="label">发起人</span><span>{{ bizDetail.request.applyUserName || '—' }}</span></div>
            <div class="info-row" v-if="bizDetail.request.remark"><span class="label">备注</span><span>{{ bizDetail.request.remark }}</span></div>
          </template>
          <div v-for="(p, idx) in (bizDetail.items || [])" :key="idx" class="part-item">
            <div class="part-head">
              <span class="part-name">{{ p.partName || p.partNo || '备件' }}</span>
              <span class="part-qty">x{{ p.quantity || 0 }}</span>
            </div>
            <div class="part-line">编号：{{ p.partNo || '—' }}　单位：{{ p.unit || '—' }}</div>
            <div class="part-line" v-if="p.brand || p.model">品牌型号：{{ p.brand || '—' }} / {{ p.model || '—' }}</div>
          </div>
        </div>

        <!-- 审批轨迹 -->
        <div v-if="history.length" class="section-card m-card" :style="{ '--i': 3 }">
          <div class="section-title">审批轨迹</div>
          <div v-for="(h, idx) in history" :key="h.id || idx" class="history-item">
            <div class="history-dot"></div>
            <div class="history-body">
              <div class="history-head">
                <span class="history-node">{{ h.nodeName || '审批节点' }}</span>
                <van-tag :type="statusTag(h.actionTag)">{{ h.actionText || '处理' }}</van-tag>
              </div>
              <div class="history-line">处理人：{{ h.approver || '—' }}</div>
              <div class="history-line" v-if="h.message">意见：{{ h.message }}</div>
              <div class="history-time">{{ fmtTime(h.createTime) }}</div>
            </div>
          </div>
        </div>

        <!-- 审批操作区 -->
        <div v-if="canApprove" class="action-spacer"></div>
        <div v-if="canApprove" class="action-bar">
          <van-field
            v-model="comment"
            type="textarea"
            :rows="2"
            autosize
            maxlength="200"
            show-word-limit
            placeholder="请输入审批意见（驳回时必填）"
            class="comment-field"
          />
          <div class="action-buttons">
            <van-button
              type="danger"
              plain
              round
              :loading="submitting"
              :disabled="submitting"
              @click="submit(false)"
            >驳回</van-button>
            <van-button
              type="primary"
              round
              :loading="submitting"
              :disabled="submitting"
              @click="submit(true)"
            >通过</van-button>
          </div>
        </div>
      </template>
    </div>
  </div>
</template>

<script>
import { getBillDetail, approveFlow } from '@/api/workflow/workflow'
import { Toast, Dialog } from 'vant'
import { billStatusText, billStatusTag } from '@/utils/workflowStatus'

export default {
  name: 'MApprovalDetail',
  data() {
    return {
      billId: null,
      readonly: false,
      loading: false,
      error: '',
      detail: null,
      comment: '',
      submitting: false
    }
  },
  computed: {
    bill() {
      return this.detail && this.detail.bill ? this.detail.bill : null
    },
    bizDetail() {
      return this.detail && this.detail.bizDetail ? this.detail.bizDetail : null
    },
    history() {
      return (this.detail && this.detail.history) || []
    },
    canApprove() {
      return !this.readonly && this.detail && this.detail.statusCode === 'processing'
    }
  },
  created() {
    this.billId = this.$route.params.billId
    this.readonly = this.$route.query.readonly === '1'
    this.loadDetail()
  },
  methods: {
    loadDetail() {
      if (!this.billId) {
        this.error = '审批单不存在'
        return
      }
      this.loading = true
      this.error = ''
      getBillDetail(this.billId).then(data => {
        this.detail = data || null
        if (!data || !data.bill) {
          this.error = '审批单不存在或已删除'
        }
      }).catch(err => {
        this.error = (err && err.message) || '审批详情加载失败'
      }).finally(() => {
        this.loading = false
      })
    },
    submit(pass) {
      if (this.submitting) return
      if (!pass && !this.comment.trim()) {
        Toast('请填写驳回意见')
        return
      }
      Dialog.confirm({
        title: pass ? '确认通过' : '确认驳回',
        message: pass ? '确认通过该审批单吗？' : '确认驳回该审批单吗？驳回后发起人可重新提交。'
      }).then(() => {
        this.doSubmit(pass)
      }).catch(() => {})
    },
    doSubmit(pass) {
      this.submitting = true
      approveFlow({
        billId: Number(this.billId),
        pass: pass,
        comment: this.comment.trim()
      }).then(() => {
        Toast(pass ? '审批已通过' : '已驳回')
        this.$router.back()
      }).catch(err => {
        Toast((err && err.message) || (err && err.msg) || '审批提交失败')
      }).finally(() => {
        this.submitting = false
      })
    },
    bizTypeText(type) {
      const map = {
        inspection_task_confirm: '点检确认',
        out_stock: '备件出库',
        in_stock: '备件入库',
        workorder_accept: '工单验收'
      }
      return map[type] || '审批'
    },
    bizTypeTag(type) {
      const map = {
        inspection_task_confirm: 'primary',
        out_stock: 'warning',
        in_stock: 'success',
        workorder_accept: 'primary'
      }
      return map[type] || 'default'
    },
    statusText(status) {
      return billStatusText(status)
    },
    statusTag(status) {
      if (status === 'info') return 'default'
      if (status === 'success' || status === 'danger' || status === 'warning' || status === 'primary') {
        return status
      }
      return billStatusTag(status)
    },
    fmtTime(value) {
      if (!value) return '—'
      const text = String(value).replace('T', ' ')
      return text.length > 19 ? text.slice(0, 19) : text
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

.page-body {
  padding: 12px 16px 24px;
}
.page-body.with-action-bar {
  padding-bottom: 190px;
}
.center-loading {
  padding-top: 100px;
  text-align: center;
  color: var(--ink-subtle);
}
.error-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 80px 0;
  color: var(--ink-muted);
  font-size: 14px;
}

.info-card,
.section-card {
  padding: 16px;
  margin-bottom: 12px;
}
.card-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}
.detail-title {
  font-size: 18px;
  font-weight: 600;
  color: var(--ink);
  line-height: 1.4;
  margin-bottom: 12px;
}
.section-title {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
  margin-bottom: 10px;
}
.section-title::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--primary);
}
.sub-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink-muted);
  margin: 14px 0 8px;
}
.info-row {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  padding: 5px 0;
  font-size: 13.5px;
  color: var(--ink);
  line-height: 1.5;
}
.info-row .label {
  flex-shrink: 0;
  color: var(--ink-subtle);
}
.info-row span:last-child {
  text-align: right;
  word-break: break-all;
}

.record-item,
.part-item {
  padding: 10px 0;
  border-top: 1px solid var(--hairline);
}
.record-head,
.part-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
}
.record-name,
.part-name {
  font-size: 14px;
  font-weight: 500;
  color: var(--ink);
}
.part-qty {
  font-size: 14px;
  font-weight: 600;
  color: var(--primary);
}
.record-line,
.part-line {
  margin-top: 4px;
  font-size: 12.5px;
  color: var(--ink-muted);
  line-height: 1.5;
  word-break: break-all;
}

.history-item {
  display: flex;
  gap: 10px;
  padding: 6px 0 14px;
}
.history-dot {
  width: 8px;
  height: 8px;
  margin-top: 6px;
  border-radius: 50%;
  background: var(--primary);
  flex-shrink: 0;
}
.history-body {
  flex: 1;
  min-width: 0;
}
.history-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.history-node {
  font-size: 14px;
  font-weight: 600;
  color: var(--ink);
}
.history-line {
  margin-top: 3px;
  font-size: 12.5px;
  color: var(--ink-muted);
  line-height: 1.5;
  word-break: break-all;
}
.history-time {
  margin-top: 3px;
  font-size: 12px;
  color: var(--ink-subtle);
}

.action-bar {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 20;
  padding: 10px 16px calc(10px + env(safe-area-inset-bottom));
  background: var(--surface);
  border-top: 1px solid var(--hairline);
  box-shadow: 0 -4px 16px rgba(13, 37, 61, 0.08);
}
.comment-field {
  padding: 8px 10px;
  background: var(--surface-2) !important;
  border: 1px solid var(--hairline);
  border-radius: 10px;
  margin-bottom: 10px;
}
::v-deep .comment-field .van-field__control {
  font-size: 13.5px;
  line-height: 1.5;
}
.action-buttons {
  display: flex;
  gap: 12px;
}
.action-buttons .van-button {
  flex: 1;
}
</style>