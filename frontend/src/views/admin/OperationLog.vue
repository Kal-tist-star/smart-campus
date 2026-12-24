<template>
  <div class="sc-view">
    <div class="sc-page-head">
      <div>
        <h1 class="sc-page-title">操作日志</h1>
        <p class="sc-page-sub">选课、成绩、审批、导出等写操作的审计记录，可按操作人、操作类型与时间范围检索。</p>
      </div>
    </div>

    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <span>日志明细</span>
          <span class="sc-faint">共 {{ total }} 条</span>
        </div>
      </template>

      <el-form class="filter-form" :inline="true" @submit.prevent>
        <el-form-item label="用户名">
          <el-input v-model="filters.username" placeholder="操作人用户名" clearable style="width: 180px"
            @keyup.enter="search" @clear="search" />
        </el-form-item>
        <el-form-item label="操作类型">
          <el-select v-model="filters.operation" placeholder="全部操作" clearable filterable allow-create
            default-first-option style="width: 190px">
            <el-option v-for="item in operationOptions" :key="item" :label="item" :value="item" />
          </el-select>
        </el-form-item>
        <el-form-item label="时间范围">
          <el-date-picker v-model="filters.timeRange" type="datetimerange" value-format="YYYY-MM-DD HH:mm:ss"
            range-separator="至" start-placeholder="开始时间" end-placeholder="结束时间" :default-time="defaultTime"
            style="width: 380px" />
        </el-form-item>
        <el-form-item class="filter-actions">
          <el-button type="primary" :loading="loading" @click="search">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>

      <div class="table-wrap">
        <el-table :data="rows" v-loading="loading" size="default">
          <el-table-column label="操作时间" width="160">
            <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
          </el-table-column>
          <el-table-column prop="username" label="用户名" width="130" show-overflow-tooltip />
          <el-table-column prop="operation" label="操作描述" min-width="140" show-overflow-tooltip />
          <el-table-column label="耗时(ms)" width="100" align="right">
            <template #default="{ row }">
              <span v-if="row.costMs === null || row.costMs === undefined" class="sc-faint">--</span>
              <span v-else :class="{ 'cost-slow': row.costMs > 1000 }">{{ row.costMs }}</span>
            </template>
          </el-table-column>
          <el-table-column label="详情" width="72" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="selected = row; showDetails = true">查看</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <el-pagination class="pager" background layout="total, sizes, prev, pager, next" :total="total"
        :current-page="page" :page-size="size" :page-sizes="[10, 20, 50]"
        @current-change="onPageChange" @size-change="onSizeChange" />
    </el-card>
    <el-dialog v-model="showDetails" title="操作详情" width="min(540px, 92vw)">
      <dl v-if="selected" class="log-details">
        <dt>操作</dt><dd>{{ selected.operation }} · {{ selected.username }}</dd>
        <dt>时间</dt><dd>{{ formatDateTime(selected.createTime) }}</dd>
        <dt>接口方法</dt><dd>{{ selected.method || '—' }}</dd>
        <dt>参数</dt><dd>{{ selected.params || '—' }}</dd>
      </dl>
    </el-dialog>
  </div>
</template>

<script setup>
import { reactive, ref, onMounted } from 'vue'
import { logApi } from '../../api'
import { formatDateTime } from '../../utils/format'

const operationOptions = ['提交审批', '审批通过', '审批驳回', '导出成绩单', '导出学生名单', '教师考勤签到']
const defaultTime = [new Date(2000, 0, 1, 0, 0, 0), new Date(2000, 0, 1, 23, 59, 59)]

const selected = ref(null)
const showDetails = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const loading = ref(false)
const filters = reactive({ username: '', operation: '', timeRange: [] })

/** 只把有值的条件发给后端，空串/空数组不传，避免后端拿到 "" 做 like */
function buildParams() {
  const params = { pageNum: page.value, pageSize: size.value }
  const username = (filters.username || '').trim()
  const operation = (filters.operation || '').trim()
  if (username) params.username = username
  if (operation) params.operation = operation
  if (Array.isArray(filters.timeRange) && filters.timeRange.length === 2) {
    params.startTime = filters.timeRange[0]
    params.endTime = filters.timeRange[1]
  }
  return params
}

async function load() {
  loading.value = true
  try {
    const data = await logApi.page(buildParams())
    rows.value = data?.records || []
    total.value = Number(data?.total || 0)
  } catch {
    /* 错误提示由 axios 拦截器统一弹出 */
  } finally {
    loading.value = false
  }
}

/** 查询始终从第 1 页开始 */
function search() {
  page.value = 1
  load()
}

function reset() {
  filters.username = ''
  filters.operation = ''
  filters.timeRange = []
  page.value = 1
  load()
}

function onPageChange(p) {
  page.value = p
  load()
}

function onSizeChange(s) {
  size.value = s
  page.value = 1
  load()
}

onMounted(load)
</script>

<style scoped>
.filter-form {
  margin-bottom: 4px;
}
.filter-form :deep(.el-form-item) {
  margin-right: 16px;
  margin-bottom: 12px;
}
.filter-actions {
  margin-right: 0;
}
.table-wrap {
  width: 100%;
}
.log-details dt { color: var(--sc-muted); margin-bottom: 4px; }
.log-details dd { margin: 0 0 16px; overflow-wrap: anywhere; white-space: pre-wrap; }
.cost-slow {
  color: var(--sc-accent);
  font-weight: 600;
}
.pager {
  margin-top: 14px;
  justify-content: flex-end;
}

@media (max-width: 760px) {
  .filter-form {
    display: block;
  }
  .filter-form :deep(.el-form-item) {
    display: flex;
    width: 100%;
    margin-right: 0;
  }
  .filter-form :deep(.el-form-item__content) {
    flex: 1;
    min-width: 0;
  }
  .filter-form :deep(.el-input),
  .filter-form :deep(.el-select),
  .filter-form :deep(.el-date-editor) {
    width: 100% !important;
  }
  .table-wrap {
    overflow-x: auto;
  }
  .table-wrap :deep(.el-table) {
    min-width: 610px;
  }
  .pager {
    justify-content: flex-start;
  }
}
</style>
