import Vue from 'vue'
import Router from 'vue-router'

Vue.use(Router)

/**
 * H5 移动端路由（维修人员工单反馈）
 * 访问入口：/m/
 */
const mobileRoutes = [
  {
    path: '/m/login',
    name: 'MLogin',
    component: () => import('@/views/m/login'),
    hidden: true,
    meta: { title: '登录' }
  },
  {
    path: '/m/home',
    name: 'MHome',
    component: () => import('@/views/m/home'),
    hidden: true,
    meta: { title: '工作台', requireAuth: true }
  },
  {
    path: '/m/orders',
    name: 'MOrders',
    component: () => import('@/views/m/orders'),
    hidden: true,
    meta: { title: '我的工单', requireAuth: true }
  },
  {
    path: '/m/order/:id',
    name: 'MOrderDetail',
    component: () => import('@/views/m/order-detail'),
    hidden: true,
    meta: { title: '工单详情', requireAuth: true }
  },
  {
    path: '/m/dispatch',
    name: 'MDispatchList',
    component: () => import('@/views/m/dispatch-list'),
    hidden: true,
    meta: { title: '工单派单', requireAuth: true }
  },
  {
    path: '/m/dispatch/:id',
    name: 'MDispatchDetail',
    component: () => import('@/views/m/dispatch-detail'),
    hidden: true,
    meta: { title: '工单派单', requireAuth: true }
  },
  {
    path: '/m/out-requests',
    name: 'MOutRequests',
    component: () => import('@/views/m/out-requests'),
    hidden: true,
    meta: { title: '我的领料申请', requireAuth: true }
  },
  {
    path: '/m/approvals',
    name: 'MApprovals',
    component: () => import('@/views/m/approvals'),
    hidden: true,
    meta: { title: '审批中心', requireAuth: true }
  },
  {
    path: '/m/approval/:billId',
    name: 'MApprovalDetail',
    component: () => import('@/views/m/approval-detail'),
    hidden: true,
    meta: { title: '审批详情', requireAuth: true }
  },
  {
    path: '/m/inspections',
    name: 'MInspections',
    component: () => import('@/views/m/inspections'),
    hidden: true,
    meta: { title: '我的点检', requireAuth: true }
  },
  {
    path: '/m/inspection/:id',
    name: 'MInspectionDetail',
    component: () => import('@/views/m/inspection-detail'),
    hidden: true,
    meta: { title: '点检填报', requireAuth: true }
  },
  {
    path: '/m/device-scan',
    name: 'MDeviceScan',
    component: () => import('@/views/m/device-scan'),
    hidden: true,
    meta: { title: '设备扫码核验', requireAuth: true }
  }
]

export default mobileRoutes
