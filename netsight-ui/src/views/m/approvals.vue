<template>
  <div class="m-approvals linear-theme">
    <van-nav-bar
      title="审批中心"
      left-arrow
      @click-left="$router.back()"
      class="light-navbar"
    />

    <van-tabs
      v-model="active"
      @change="handleTabChange"
      class="approval-tabs"
      color="#533afd"
      line-width="28px"
      title-active-color="#0d253d"
      title-inactive-color="#64748d"
    >
      <van-tab :title="todoTitle" name="todo"></van-tab>
      <van-tab :title="doneTitle" name="done"></van-tab>
    </van-tabs>

    <van-pull-refresh v-model="refreshing" @refresh="refreshCurrent">
      <div class="page-body">
        <!-- 待我审批 -->
        <template v-if="active === 'todo'">
          <van-loading v-if="todoLoading && todoList.length === 0" size="24" class="center-loading">加载中...</van-loading>
          <template v-else>
            <div
              v-for="(item, idx) in todoList"
              :key="item.taskId || item.billId"
              class="approval-card m-card is-tappable"
              :style="{ '--i': Math.min(idx, 8) }"
              @click="openDetail(item, false)"
            >
              <div class="card-top">
                <div class="card-badges">
                  <van-tag :type="bizTypeTag(item.bizType)">{{ bizTypeText(item.bizType) }}</van-tag>
                  <van-tag type="warning">{{ item.statusText || '审批中' }}</van-tag>
                </div>
                <span class="card-arrow">›</span>
              </div>
              <div class="card-title-row">
                <span class="icon-bubble bubble-violet sm"><van-icon name="passed" size="16" /></span>
                <div class="card-title">{{ item.title || '待审批事项' }}</div>
              </div>
              <div class="card-meta">
                <div class="meta-grid">
                  <div class="meta-item">
                    <div class="meta-label">发起人</div>
                    <div class="meta-value">{{ item.applyUserName || '—' }}</div>
                  </div>
                  <div class="meta-item">
                    <div class="meta-label">当前节点</div>
                    <div class="meta-value">{{ item.nodeName || '—' }}</div>
                  </div>
                </div>
              </div>
              <div class="card-foot">
                <span class="foot-flow"><van-icon name="apps-o" size="13" /> {{ item.flowName || '—' }}</span>
                <span class="foot-time">{{ fmtTime(item.createTime) }}</span>
              </div>
            </div>
            <van-empty v-if="!todoLoading && todoList.length === 0" description="暂无待审批事项" />
          </template>
        </template>

        <!-- 历史已办 -->
        <template v-else>
          <van-list
            v-model="doneLoading"
            :finished="doneFinished"
            :finished-text="doneList.length > 0 ? '没有更多了' : ''"
            @load="loadDone"
          >
            <div
              v-for="(item, idx) in doneList"
              :key="item.hisId || item.billId"
              class="approval-card m-card is-tappable"
              :style="{ '--i': Math.min(idx, 8) }"
              @click="openDetail(item, true)"
            >
              <div class="card-top">
                <div class="card-badges">
                  <van-tag :type="bizTypeTag(item.bizType)">{{ bizTypeText(item.bizType) }}</van-tag>
                  <van-tag :type="statusTag(item.currentStatusTag || item.currentBillStatus)">
                    {{ item.currentStatusText || statusText(item.currentBillStatus) }}
                  </van-tag>
                </div>
                <span class="card-arrow">›</span>
              </div>
              <div class="card-title-row">
                <span class="icon-bubble bubble-sky sm"><van-icon name="records-o" size="16" /></span>
                <div class="card-title">{{ item.title || '审批事项' }}</div>
              </div>
              <div class="card-meta">
                <div class="meta-grid">
                  <div class="meta-item">
                    <div class="meta-label">发起人</div>
                    <div class="meta-value">{{ item.applyUserName || '—' }}</div>
                  </div>
                  <div class="meta-item">
                    <div class="meta-label">我的结果</div>
                    <div class="meta-value">{{ item.actionText || '—' }}</div>
                  </div>
                </div>
              </div>
              <div v-if="item.myComment" class="card-comment">
                <span class="comment-label">我的意见</span>{{ item.myComment }}
              </div>
              <div class="card-foot">
                <span class="foot-flow"><van-icon name="apps-o" size="13" /> {{ item.flowName || '—' }}</span>
                <span class="foot-time">{{ fmtTime(item.approveTime) }}</span>
              </div>
            </div>
            <van-empty v-if="!doneLoading && doneList.length === 0" description="暂无历史已办" />
          </van-list>
        </template>
      </div>
    </van-pull-refresh>
  </div>
</template>

<script>
import { listMyTodo, listMyDone } from '@/api/workflow/workflow'
import { Toast } from 'vant'
import { billStatusText, billStatusTag } from '@/utils/workflowStatus'

export default {
  name: 'MApprovals',
  data() {
    return {
      active: 'todo',
      refreshing: false,
      todoLoading: false,
      todoList: [],
      doneLoading: false,
      doneFinished: false,
      doneList: [],
      doneTotal: 0,
      pageNum: 1,
      pageSize: 10
    }
  },
  computed: {
    todoTitle() {
      if (this.todoList.length === 0) return '待我审批'
      return '待我审批(' + this.todoList.length + ')'
    },
    doneTitle() {
      if (!this.doneTotal) return '历史已办'
      return '历史已办(' + this.doneTotal + ')'
    }
  },
  created() {
    if (this.$route.query.tab === 'done') {
      this.active = 'done'
    } else {
      this.loadTodo()
    }
  },
  methods: {
    loadTodo() {
      this.todoLoading = true
      listMyTodo().then(data => {
        this.todoList = Array.isArray(data) ? data : []
      }).catch(() => {
        Toast('待办加载失败')
      }).finally(() => {
        this.todoLoading = false
        this.refreshing = false
      })
    },
    resetDone() {
      this.doneList = []
      this.doneTotal = 0
      this.pageNum = 1
      this.doneFinished = false
      this.doneLoading = false
    },
    loadDone() {
      if (this.doneLoading) return
      this.doneLoading = true
      listMyDone({ pageNum: this.pageNum, pageSize: this.pageSize }).then(data => {
        const rows = (data && data.rows) || []
        this.doneTotal = (data && data.total) || 0
        this.doneList = this.pageNum === 1 ? rows : this.doneList.concat(rows)
        this.pageNum += 1
        this.doneFinished = this.doneList.length >= this.doneTotal || rows.length < this.pageSize
      }).catch(() => {
        this.doneFinished = true
        Toast('已办加载失败')
      }).finally(() => {
        this.doneLoading = false
        this.refreshing = false
      })
    },
    handleTabChange() {
      this.refreshing = false
      if (this.active === 'todo') {
        this.loadTodo()
      } else {
        this.resetDone()
      }
    },
    refreshCurrent() {
      if (this.active === 'todo') {
        this.loadTodo()
      } else {
        this.resetDone()
        this.loadDone()
      }
    },
    openDetail(item, readonly) {
      if (!item || !item.billId) {
        Toast('审批单尚未关联')
        return
      }
      this.$router.push({
        path: '/m/approval/' + item.billId,
        query: { readonly: readonly ? '1' : '0' }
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
      return text.length > 16 ? text.slice(0, 16) : text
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

::v-deep .approval-tabs .van-tabs__wrap {
  background: var(--surface);
  border-bottom: 1px solid var(--hairline);
}
::v-deep .approval-tabs .van-tab {
  font-size: 14px;
}

.page-body {
  min-height: calc(100vh - 100px);
  padding: 12px 16px 24px;
}
.center-loading {
  padding-top: 80px;
  text-align: center;
  color: var(--ink-subtle);
}

.approval-card {
  margin-bottom: 12px;
  padding: 14px 16px 12px;
}
.card-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}
.card-badges {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.card-arrow {
  color: var(--ink-faint);
  font-size: 18px;
  line-height: 1;
  flex-shrink: 0;
}
.card-title-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 12px;
}
.card-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
  line-height: 1.45;
  min-width: 0;
  padding-top: 1px;
}
.card-meta {
  padding: 10px 12px;
  background: var(--surface-2);
  border-radius: 10px;
}
.meta-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px 12px;
}
.meta-item {
  min-width: 0;
}
.meta-label {
  font-size: 11px;
  color: var(--ink-faint);
  line-height: 1.4;
}
.meta-value {
  margin-top: 2px;
  font-size: 13px;
  color: var(--ink-muted);
  line-height: 1.45;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.card-comment {
  margin-top: 8px;
  padding: 8px 10px;
  background: var(--primary-soft);
  border-radius: 9px;
  font-size: 12.5px;
  color: var(--ink-muted);
  line-height: 1.5;
  word-break: break-all;
}
.comment-label {
  display: inline-block;
  margin-right: 6px;
  color: var(--primary-ink);
  font-weight: 600;
}
.card-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--hairline);
  font-size: 12px;
  color: var(--ink-subtle);
}
.foot-flow {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
.foot-time {
  flex-shrink: 0;
}
</style>