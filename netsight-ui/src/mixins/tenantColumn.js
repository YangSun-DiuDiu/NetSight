import { listTenant } from '@/api/system/tenant'

/**
 * 通知中心列表「所属租户」公共逻辑
 * - 仅超管（super_admin）加载租户选项并展示租户列；普通租户只看本租户，加列是噪音
 * - tenantMap: tenantId -> tenantName，供列表列渲染名称 + 副行 ID
 * - 注意：/system/tenant/list 带超管权限，普通租户调不通，故 created 内先判 isSuperAdmin
 */
export default {
  data() {
    return {
      tenantOptions: [],
      tenantMap: {}
    }
  },
  computed: {
    isSuperAdmin() {
      return (this.$store.getters.roles || []).includes('super_admin')
    }
  },
  created() {
    if (this.isSuperAdmin) {
      this.loadTenantOptions()
    }
  },
  methods: {
    loadTenantOptions() {
      listTenant({ pageNum: 1, pageSize: 200 }).then(data => {
        this.tenantOptions = (data && data.rows) || []
        const map = {}
        this.tenantOptions.forEach(t => { map[t.id] = t.tenantName })
        this.tenantMap = map
      })
    },
    /** 租户列主行文案：基线行显示“平台基线”，其余优先租户名，兜底 #ID */
    tenantLabel(tenantId) {
      if (tenantId === 0 || tenantId === '0') return '平台基线'
      return this.tenantMap[tenantId] || ('租户#' + tenantId)
    }
  }
}
