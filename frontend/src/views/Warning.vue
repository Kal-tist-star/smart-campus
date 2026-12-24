<template>
  <div class="sc-view">
    <div class="sc-page-head">
      <div>
        <h1 class="sc-page-title">学业预警</h1>
        <p class="sc-page-sub">
          系统每天 08:00 自动扫描全体学生，加权绩点低于 2.0 或不及格门数达到 2 门即生成预警，并把提醒推送给所在班级辅导员。
        </p>
      </div>
      <div class="head-actions">
        <el-button type="primary" :loading="checking" @click="runCheck">检测全体学生</el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-alert v-if="loadError" title="预警数据加载失败，请点击刷新重试" type="error" :closable="false" />
    <template v-else-if="loaded">
    <div class="stat-grid">
      <div class="stat-card">
        <span class="stat-label">预警人数</span>
        <strong class="stat-value">{{ rows.length }}</strong>
        <span class="stat-hint">本学期累计</span>
      </div>
      <div class="stat-card">
        <span class="stat-label">绩点低于 1.0</span>
        <strong class="stat-value danger">{{ severeCount }}</strong>
        <span class="stat-hint">最高风险</span>
      </div>
      <div class="stat-card">
        <span class="stat-label">不及格 2 门以上</span>
        <strong class="stat-value warn">{{ failCountHit }}</strong>
        <span class="stat-hint">需重点谈话</span>
      </div>
      <div class="stat-card">
        <span class="stat-label">已推送通知</span>
        <strong class="stat-value">{{ notifiedCount }}</strong>
        <span class="stat-hint">辅导员已收到</span>
      </div>
    </div>

    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <span>预警明细</span>
          <span class="sc-faint">{{ semesterLabel }}</span>
        </div>
      </template>

      <div class="table-wrap">
        <el-table :data="rows" v-loading="loading" size="default" empty-text="暂无预警学生">
          <el-table-column prop="studentNo" label="学号" width="120" />
          <el-table-column prop="studentName" label="姓名" width="100" />
          <el-table-column prop="className" label="班级" min-width="150" show-overflow-tooltip />
          <el-table-column label="绩点" width="100" align="center">
            <template #default="{ row }">
              <span class="gpa" :class="gpaClass(row.gpa)">{{ formatGpa(row.gpa) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="不及格门数" width="110" align="center">
            <template #default="{ row }">
              <span :class="{ 'fail-hit': Number(row.failCount) >= 2 }">{{ row.failCount ?? 0 }}</span>
            </template>
          </el-table-column>
          <el-table-column label="预警内容" min-width="320">
            <template #default="{ row }">
              <el-tooltip v-if="row.content" :content="row.content" placement="top" :show-after="300">
                <span class="content-text">{{ row.content }}</span>
              </el-tooltip>
              <span v-else class="sc-faint">--</span>
            </template>
          </el-table-column>
          <el-table-column label="推送" width="90" align="center">
            <template #default="{ row }">
              <el-tag v-if="row.notified" size="small" type="success" effect="plain">已推送</el-tag>
              <el-tag v-else size="small" type="info" effect="plain">未推送</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="生成时间" width="160">
            <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
          </el-table-column>
        </el-table>
      </div>

      <div class="mobile-list">
        <div v-for="row in rows" :key="row.id" class="mobile-card">
          <div class="mobile-head">
            <span class="mobile-name">{{ row.studentName }}</span>
            <span class="gpa" :class="gpaClass(row.gpa)">{{ formatGpa(row.gpa) }}</span>
          </div>
          <div class="mobile-meta">{{ row.studentNo }} · {{ row.className || '未分班' }}</div>
          <p class="mobile-content">{{ row.content || '--' }}</p>
          <div class="mobile-foot">
            <span>不及格 {{ row.failCount ?? 0 }} 门 · {{ row.notified ? '已推送' : '未推送' }}</span>
            <span>{{ formatDateTime(row.createTime) }}</span>
          </div>
        </div>
        <el-empty v-if="!loading && !rows.length" description="暂无预警学生" />
      </div>
    </el-card>
    </template>
    <p v-else role="status">正在加载学业预警…</p>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { warningApi } from '../api'
import { formatDateTime } from '../utils/format'

const rows = ref([])
const loaded = ref(false)
const loadError = ref(false)
const loading = ref(false)
const checking = ref(false)

const severeCount = computed(() => rows.value.filter(r => gpaClass(r.gpa) === 'gpa-danger').length)
const failCountHit = computed(() => rows.value.filter(r => Number(r.failCount) >= 2).length)
const notifiedCount = computed(() => rows.value.filter(r => r.notified).length)
const semesterLabel = computed(() => rows.value[0]?.semester || '当前学期')

function formatGpa(gpa) {
  if (gpa === null || gpa === undefined || gpa === '') return '--'
  return Number(gpa).toFixed(2)
}

function gpaClass(gpa) {
  const v = Number(gpa)
  if (gpa == null || gpa === '' || !Number.isFinite(v) || v < 0) return ''
  if (v < 1) return 'gpa-danger'
  if (v < 2) return 'gpa-warn'
  return 'gpa-ok'
}

async function load() {
  loading.value = true
  try {
    const data = await warningApi.list()
    rows.value = Array.isArray(data) ? data : []
    loaded.value = true
    loadError.value = false
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}

async function runCheck() {
  checking.value = true
  try {
    const r = await warningApi.check()
    const parts = [
      `扫描 ${r?.scanned ?? 0} 人`,
      `命中 ${r?.triggered ?? 0} 人`,
      `新增 ${r?.created ?? 0}`,
      `更新 ${r?.updated ?? 0}`,
      `推送 ${r?.notified ?? 0} 条`
    ]
    ElMessage.success(`检测完成：${parts.join('，')}${r?.llmUsed ? '（AI 生成）' : '（规则模板）'}`)
    await load()
  } catch {
    /* 错误提示由 axios 拦截器统一弹出 */
  } finally {
    checking.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.head-actions {
  display: flex;
  gap: 10px;
  flex-shrink: 0;
}
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}
.stat-card {
  background: var(--sc-surface);
  border: 1px solid var(--sc-border);
  border-radius: 12px;
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.stat-label {
  font-size: 13px;
  color: var(--sc-muted);
}
.stat-value {
  font-size: 26px;
  line-height: 1.2;
  font-family: var(--sc-font-serif);
}
.stat-value.danger {
  color: var(--sc-danger);
}
.stat-value.warn {
  color: var(--sc-accent);
}
.stat-hint {
  font-size: 12px;
  color: var(--sc-muted);
}
.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.table-wrap {
  width: 100%;
}
.gpa {
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}
.gpa-danger {
  color: var(--sc-danger);
}
.gpa-warn {
  color: var(--sc-accent);
}
.gpa-ok {
  color: #2f9e44;
}
.fail-hit {
  color: var(--sc-danger);
  font-weight: 600;
}
.content-text {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: middle;
  font-size: 13px;
  color: var(--sc-muted);
}
.mobile-list {
  display: none;
}

@media (max-width: 760px) {
  .sc-page-head {
    flex-direction: column;
    align-items: flex-start;
    gap: 10px;
  }
  .head-actions {
    width: 100%;
  }
  .head-actions :deep(.el-button) {
    flex: 1;
  }
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }
  .stat-value {
    font-size: 22px;
  }
  .table-wrap {
    display: none;
  }
  .mobile-list {
    display: block;
  }
  .mobile-card {
    border: 1px solid var(--sc-border);
    border-radius: 12px;
    padding: 14px;
    margin-bottom: 12px;
    background: var(--sc-surface);
  }
  .mobile-head {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
  }
  .mobile-name {
    font-size: 16px;
    font-weight: 600;
  }
  .mobile-meta {
    font-size: 12px;
    color: var(--sc-muted);
    margin-top: 4px;
  }
  .mobile-content {
    font-size: 13px;
    line-height: 1.6;
    color: var(--sc-text, #333);
    margin: 10px 0;
  }
  .mobile-foot {
    display: flex;
    justify-content: space-between;
    font-size: 12px;
    color: var(--sc-muted);
  }
}
</style>
