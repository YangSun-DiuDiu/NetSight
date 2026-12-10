import request from '@/utils/request'

// 通知路由规则（自动发送策略）
// 提交口径：ruleName / eventType / templateId / receiverStrategyJson / enabled；
// v6：一个规则通过 templateId 绑定一个模板，模板再绑定一个渠道实例（1:1:1），无条件匹配。

// 规则分页查询
export function listRule(query) {
  return request({
    url: '/alert/rule/list',
    method: 'get',
    params: query
  }).then(res => res.data)
}

// 新增规则
export function addRule(data) {
  return request({
    url: '/alert/rule',
    method: 'post',
    data: data
  })
}

// 修改规则
export function updateRule(data) {
  return request({
    url: '/alert/rule',
    method: 'put',
    data: data
  })
}

// 删除规则
export function delRule(id) {
  return request({
    url: '/alert/rule/' + id,
    method: 'delete'
  })
}
