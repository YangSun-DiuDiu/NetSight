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
      color="#5e6ad2"
      line-width="28px"
      title-active-color="#1f2937"
      title-inactive-color="#9ca3af"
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
              v-for="item in todoList"
              :key="item.taskId || item.billId"
              class="approval-card"
              @click="openDetail(item, false)"
            >
              <div class="card-top">
                <van-tag :type="bizTypeTag(item.bizType)">{{ bizTypeText(item.bizType) }}</van-tag>
                <van-tag type="warning">{{ item.statusText || '审批中' }}</van-tag>
              </div>
              <div class="card-title">{{ item.title || '待审批事项' }}</div>
              <div class="card-meta">
                <span>发起人：{{ item.applyUserName || '—' }}</span>
                <span>当前节点：{{ item.nodeName || '—' }}</span>
              </div>
              <div class="card-foot">
                <span>{{ item.flowName || '—' }}</span>
                <span>{{ fmtTime(item.createTime) }}</span>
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
              v-for="item in doneList"
              :key="item.hisId || item.billId"
              class="approval-card"
              @click="openDetail(item, true)"
            >
              <div class="card-top">
                <van-tag :type="bizTypeTag(item.bizType)">{{ bizTypeText(item.bizType) }}</van-tag>
                <van-tag :type="statusTag(item.currentStatusTag || item.currentBillStatus)">
                  {{ item.currentStatusText || statusText(item.currentBillStatus) }}
                </van-tag>
              </div>
              <div class="card-title">{{ item.title || '审批事项' }}</div>
              <div class="card-meta">
                <span>发起人：{{ item.applyUserName || '—' }}</span>
                <span>我的结果：{{ item.actionText || '—' }}</span>
              </div>
              <div v-if="item.myComment" class="card-comment">意见：{{ item.myComment }}</div>
              <div class="card-foot">
                <span>{{ item.flowName || '—' }}</span>
                <span>{{ fmtTime(item.approveTime) }}</span>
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
  --canvas: #f7f8f8;
  --surface: #ffffff;
  --hairline: #e6e7ea;
  --ink: #1f2937;
  --ink-muted: #6b7280;
  --ink-subtle: #9ca3af;
  --primary: #5e6ad2;

  min-height: 100vh;
  background: var(--canvas);
  font-family: -apple-system, BlinkMacSystemFont, 'SF Pro Display', 'Inter', system-ui, sans-serif;
}

::v-deep .light-navbar {
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 1px 0 0 var(--hairline);
}
::v-deep .light-navbar .van-nav-bar__title {
  color: var(--ink);
  font-weight: 600;
}
::v-deep .light-navbar .van-icon {
  color: var(--ink) !important;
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
  padding: 14px 16px;
  background: var(--surface);
  border: 1px solid var(--hairline);
  border-radius: 14px;
  transition: background 0.15s ease;
}
.approval-card:active {
  background: #f5f6f7;
}
.card-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}
.card-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
  line-height: 1.45;
  margin-bottom: 10px;
}
.card-meta {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 13px;
  color: var(--ink-muted);
}
.card-comment {
  margin-top: 8px;
  padding: 8px 10px;
  background: #f7f8fa;
  border-radius: 8px;
  font-size: 12.5px;
  color: var(--ink-muted);
  line-height: 1.5;
  word-break: break-all;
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
.card-foot span:first-child {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.card-foot span:last-child {
  flex-shrink: 0;
}
</style>