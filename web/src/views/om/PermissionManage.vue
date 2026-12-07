<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  fetchPermissions,
  fetchRoleDetail,
  fetchRoles,
  fetchUsers,
  updateRolePermissions,
  updateRoleScopes,
  updateUserRoles,
} from '@/api/system'
import { getUser, hasPermission } from '@/api/session'

/**
 * 权限管理（FR-OM-27 用户角色 / FR-OM-28 组织数据范围）。
 *
 * 界面只负责配置；「角色权限 + 数据范围」双条件判定在服务端完成（IR-10）。
 * 因此这里既允许编辑权限码，也允许编辑数据范围，两者缺一都会让账号实际越权或看不到数据。
 */

const user = getUser('om')
const canManage = computed(() => hasPermission(user, 'system:manage'))

const tab = ref('users')

/* ---------------- 用户 ---------------- */
const users = ref([])
const roles = ref([])
const userLoading = ref(false)
const keyword = ref('')

async function loadUsers() {
  userLoading.value = true
  try {
    const r = await fetchUsers({ keyword: keyword.value || undefined })
    users.value = r.list || []
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '用户列表加载失败')
  } finally {
    userLoading.value = false
  }
}

async function loadRoles() {
  try {
    const r = await fetchRoles()
    roles.value = r.list || []
  } catch (e) {
    roles.value = []
  }
}

const roleNameById = computed(() => {
  const m = new Map()
  for (const r of roles.value) m.set(r.id, r.name)
  return m
})

const userDialog = reactive({ open: false, saving: false, row: null, roleIds: [] })

function openUserRoles(row) {
  if (!canManage.value) return
  userDialog.row = row
  userDialog.roleIds = [...(row.roleIds || [])]
  userDialog.open = true
}

async function saveUserRoles() {
  userDialog.saving = true
  try {
    await updateUserRoles(userDialog.row.id, userDialog.roleIds)
    ElMessage.success('角色已更新（变更已记入审计）')
    userDialog.open = false
    loadUsers()
    loadRoles()
  } catch (e) {
    // 拦截器已提示
  } finally {
    userDialog.saving = false
  }
}

/* ---------------- 角色 ---------------- */
const activeRoleId = ref(null)
const roleDetail = ref(null)
const permissions = ref([])
const roleLoading = ref(false)

const permissionGroups = computed(() => {
  const groups = new Map()
  for (const p of permissions.value) {
    if (!groups.has(p.module)) groups.set(p.module, [])
    groups.get(p.module).push(p)
  }
  return Array.from(groups.entries()).map(([module, list]) => ({ module, list }))
})

const MODULE_TEXT = {
  dashboard: '工作台',
  monitor: '监控',
  alert: '告警',
  ticket: '工单',
  inspect: '巡检',
  automation: '自动化',
  cmdb: '资产',
  report: '报表',
  audit: '审计',
  system: '系统',
  es: '自助端',
}

async function loadPermissions() {
  try {
    const r = await fetchPermissions()
    permissions.value = r.list || []
  } catch (e) {
    permissions.value = []
  }
}

async function openRole(roleId) {
  activeRoleId.value = roleId
  roleLoading.value = true
  try {
    roleDetail.value = await fetchRoleDetail(roleId)
  } catch (e) {
    ElMessage.error(e?.response?.data?.message || '角色详情加载失败')
    roleDetail.value = null
  } finally {
    roleLoading.value = false
  }
}

async function savePermissions() {
  if (!roleDetail.value) return
  try {
    await updateRolePermissions(roleDetail.value.id, roleDetail.value.permissionIds || [])
    ElMessage.success('权限已保存（变更已记入审计）')
    loadRoles()
  } catch (e) {
    // 拦截器已提示
  }
}

/** 数据范围用 "TYPE:id" 字符串在界面上多选，提交前还原成结构化对象 */
const scopeSelection = ref([])

function syncScopeSelection(detail) {
  scopeSelection.value = (detail.scopes || []).map((s) => `${s.scopeType}:${s.scopeId}`)
}

async function saveScopes() {
  if (!roleDetail.value) return
  const scopes = scopeSelection.value.map((v) => {
    const [scopeType, scopeId] = v.split(':')
    return { scopeType, scopeId: Number(scopeId) }
  })
  try {
    await updateRoleScopes(roleDetail.value.id, scopes)
    ElMessage.success('数据范围已保存（变更已记入审计）')
    await openRole(roleDetail.value.id)
  } catch (e) {
    // 拦截器已提示
  }
}

function scopeOptionsByType(type) {
  return (roleDetail.value?.scopeOptions || []).filter((o) => o.scopeType === type)
}

function onRoleSelect(roleId) {
  openRole(roleId).then(() => {
    if (roleDetail.value) syncScopeSelection(roleDetail.value)
  })
}

onMounted(async () => {
  await loadRoles()
  await loadPermissions()
  await loadUsers()
  if (roles.value.length) {
    onRoleSelect(roles.value[0].id)
  }
})
</script>

<template>
  <div class="perm">
    <el-alert
      v-if="!canManage"
      type="warning"
      :closable="false"
      show-icon
      title="当前账号无授权管理权限，页面仅可查看配置结果，不能修改"
      class="gap"
    />

    <el-tabs v-model="tab">
      <!-- ---------------- 用户 ---------------- -->
      <el-tab-pane label="用户与角色" name="users">
        <div class="toolbar">
          <el-input
            v-model="keyword"
            size="small"
            style="width: 220px"
            placeholder="按用户名 / 姓名搜索"
            clearable
            @keyup.enter="loadUsers"
          />
          <el-button size="small" :loading="userLoading" @click="loadUsers">查询</el-button>
          <span class="hint">一人可多角色；实际可见数据还受角色数据范围限制</span>
        </div>

        <el-table v-loading="userLoading" :data="users" size="small" empty-text="暂无用户">
          <el-table-column prop="username" label="用户名" width="140" />
          <el-table-column prop="displayName" label="姓名" width="120" />
          <el-table-column prop="deptName" label="部门" min-width="140" />
          <el-table-column label="角色" min-width="220">
            <template #default="{ row }">
              <el-tag v-for="rid in row.roleIds" :key="rid" size="small" class="role-tag">
                {{ roleNameById.get(rid) || `#${rid}` }}
              </el-tag>
              <span v-if="!row.roleIds || !row.roleIds.length" class="hint">未分配</span>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
                {{ row.status === 1 ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="100" fixed="right">
            <template #default="{ row }">
              <el-button v-if="canManage" link type="primary" size="small" @click="openUserRoles(row)">
                分配角色
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ---------------- 角色 ---------------- -->
      <el-tab-pane label="角色权限与数据范围" name="roles">
        <div class="role-layout">
          <aside class="role-list">
            <div
              v-for="r in roles"
              :key="r.id"
              class="role-item"
              :class="{ active: r.id === activeRoleId }"
              @click="onRoleSelect(r.id)"
            >
              <div class="role-name">
                {{ r.name }}
                <el-tag v-if="r.builtin" size="small" type="info">内置</el-tag>
              </div>
              <div class="role-meta">{{ r.code }} · {{ r.userCount }} 人</div>
            </div>
          </aside>

          <section v-loading="roleLoading" class="role-detail">
            <template v-if="roleDetail">
              <h4 class="section-title">功能权限</h4>
              <p class="section-hint">
                勾选后该角色可通过对应模块的入口与接口；越权请求仍会被服务端拦截（IR-10）
              </p>

              <div v-for="g in permissionGroups" :key="g.module" class="perm-group">
                <div class="group-name">{{ MODULE_TEXT[g.module] || g.module }}</div>
                <el-checkbox-group v-model="roleDetail.permissionIds">
                  <el-checkbox v-for="p in g.list" :key="p.id" :value="p.id" :label="p.id" :disabled="!canManage">
                    {{ p.name }}
                    <span class="perm-code">{{ p.code }}</span>
                  </el-checkbox>
                </el-checkbox-group>
              </div>

              <div class="section-actions">
                <el-button v-if="canManage" type="primary" size="small" @click="savePermissions">
                  保存权限
                </el-button>
              </div>

              <h4 class="section-title">数据范围</h4>
              <p class="section-hint">
                未配置任何范围时，该角色只能看到「无归属」数据；组织/业务线/机房任一命中即可见
              </p>

              <el-checkbox-group v-model="scopeSelection" class="scope-group">
                <div v-for="type in ['ORG', 'BIZ', 'IDC']" :key="type" class="scope-row">
                  <span class="scope-type">{{ type === 'ORG' ? '组织' : type === 'BIZ' ? '业务线' : '机房' }}</span>
                  <el-checkbox
                    v-for="o in scopeOptionsByType(type)"
                    :key="`${type}:${o.id}`"
                    :value="`${type}:${o.id}`"
                    :label="`${type}:${o.id}`"
                    :disabled="!canManage"
                  >
                    {{ o.name }}
                  </el-checkbox>
                  <span v-if="!scopeOptionsByType(type).length" class="hint">无可用项</span>
                </div>
              </el-checkbox-group>

              <div class="section-actions">
                <el-button v-if="canManage" type="primary" size="small" @click="saveScopes">
                  保存数据范围
                </el-button>
                <span class="hint">当前影响 {{ roleDetail.userCount }} 个账号</span>
              </div>
            </template>
            <el-empty v-else description="请选择左侧角色" :image-size="70" />
          </section>
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="userDialog.open" title="分配角色" width="440px">
      <p v-if="userDialog.row" class="dialog-sub">
        {{ userDialog.row.displayName }}（{{ userDialog.row.username }}）
      </p>
      <el-checkbox-group v-model="userDialog.roleIds">
        <el-checkbox v-for="r in roles" :key="r.id" :value="r.id" :label="r.id">
          {{ r.name }}
          <span class="perm-code">{{ r.code }}</span>
        </el-checkbox>
      </el-checkbox-group>
      <template #footer>
        <el-button size="small" @click="userDialog.open = false">取消</el-button>
        <el-button size="small" type="primary" :loading="userDialog.saving" @click="saveUserRoles">
          保存
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.perm {
  background: #fff;
  border: 1px solid #e4eaf4;
  border-radius: 10px;
  padding: 8px 16px 18px;
}

.gap {
  margin-bottom: 10px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.hint {
  font-size: 12px;
  color: #8794a8;
}

.role-tag {
  margin-right: 6px;
}

.role-layout {
  display: flex;
  gap: 16px;
}

.role-list {
  width: 230px;
  flex: 0 0 230px;
  border-right: 1px solid #eef2f8;
  padding-right: 12px;
}

.role-item {
  padding: 9px 10px;
  border-radius: 8px;
  cursor: pointer;
  margin-bottom: 4px;
}

.role-item:hover {
  background: #f5f9ff;
}

.role-item.active {
  background: #eaf3ff;
}

.role-name {
  font-size: 13px;
  color: #12233a;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 6px;
}

.role-meta {
  margin-top: 2px;
  font-size: 11.5px;
  color: #8794a8;
}

.role-detail {
  flex: 1;
  min-width: 0;
}

.section-title {
  margin: 6px 0 4px;
  font-size: 13px;
  color: #0e1a2b;
}

.section-hint {
  margin: 0 0 10px;
  font-size: 12px;
  color: #8794a8;
}

.perm-group {
  margin-bottom: 10px;
}

.group-name {
  font-size: 12.5px;
  color: #3c4b60;
  font-weight: 600;
  margin-bottom: 4px;
}

.perm-code {
  margin-left: 4px;
  font-size: 11px;
  color: #9aa8bd;
}

.section-actions {
  margin: 10px 0 18px;
  display: flex;
  align-items: center;
  gap: 10px;
}

.scope-group {
  display: block;
}

.scope-row {
  margin-bottom: 6px;
}

.scope-type {
  display: inline-block;
  width: 62px;
  font-size: 12.5px;
  color: #3c4b60;
}

.dialog-sub {
  margin: 0 0 12px;
  font-size: 13px;
  color: #3c4b60;
}
</style>
