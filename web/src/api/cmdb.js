import request from './request'

/** 台账分页查询。服务端按角色权限 + 数据可见范围过滤，前端不做二次筛选。 */
export function fetchAssets(params, portal = 'om') {
  return request.get('/cmdb/assets', { params, portal })
}

/** 台账详情 */
export function fetchAsset(ciNo, portal = 'om') {
  return request.get(`/cmdb/assets/${encodeURIComponent(ciNo)}`, { portal })
}

/** 依赖关系：direction=forward 我依赖谁 / reverse 谁依赖我 */
export function fetchRelations(ciNo, direction = 'forward', portal = 'om') {
  return request.get(`/cmdb/assets/${encodeURIComponent(ciNo)}/relations`, {
    params: { direction },
    portal,
  })
}

/**
 * 变更记录（FR-OM-20 追溯）：类型、时间、操作人、关联工单，只读。
 * 后端只提供读，没有改/删入口——追溯记录被改过就不再是证据。
 */
export function fetchAssetChanges(ciNo, limit = 20, portal = 'om') {
  return request.get(`/cmdb/assets/${encodeURIComponent(ciNo)}/changes`, {
    params: { limit },
    portal,
  })
}

/** 历史版本快照（FR-OM-20）：与 cmdb_ci.version 对应，可回查任意历史形态 */
export function fetchAssetVersions(ciNo, limit = 10, portal = 'om') {
  return request.get(`/cmdb/assets/${encodeURIComponent(ciNo)}/versions`, {
    params: { limit },
    portal,
  })
}

/** 组织/机房/业务线字典与枚举 */
export function fetchMeta(portal = 'om') {
  return request.get('/cmdb/meta', { portal })
}

/** 新建资产（需 cmdb:write，后端二次校验） */
export function createAsset(payload, portal = 'om') {
  return request.post('/cmdb/assets', payload, { portal })
}

/** 更新资产（乐观锁：服务端按 version 判定冲突，返回 409） */
export function updateAsset(ciNo, payload, portal = 'om') {
  return request.put(`/cmdb/assets/${encodeURIComponent(ciNo)}`, payload, { portal })
}

/** 删除资产（含关系与扩展属性） */
export function deleteAsset(ciNo, portal = 'om') {
  return request.delete(`/cmdb/assets/${encodeURIComponent(ciNo)}`, { portal })
}
