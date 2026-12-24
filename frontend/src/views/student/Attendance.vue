<template>
  <div class="sc-view">
    <header class="sc-page-head">
      <div>
        <h1 class="sc-page-title">我的出勤</h1>
        <p class="sc-page-sub">按课程汇总本学期签到记录，出勤率 = 出勤次数 / 总课次。</p>
      </div>
      <el-button type="primary" plain size="small" :loading="loading" @click="load">刷新</el-button>
    </header>

    <div class="stat-grid">
      <el-card shadow="never" class="stat-card">
        <div class="stat-label">总课程数</div>
        <div class="stat-value">{{ rows.length }}</div>
      </el-card>
      <el-card shadow="never" class="stat-card">
        <div class="stat-label">总课次</div>
        <div class="stat-value">{{ totalTimes }}</div>
      </el-card>
      <el-card shadow="never" class="stat-card accent">
        <div class="stat-label">总出勤率</div>
        <div class="stat-value">{{ overallRate }}</div>
      </el-card>
    </div>

    <el-card shadow="never">
      <template #header>
        <div class="card-head"><span>课程出勤明细</span></div>
      </template>

      <el-table class="attendance-table" :data="rows" v-loading="loading" style="width: 100%"
                empty-text="暂无考勤记录">
        <el-table-column prop="courseName" label="课程" min-width="160" />
        <el-table-column prop="present" label="出勤" width="80" />
        <el-table-column prop="absent" label="缺勤" width="80" />
        <el-table-column prop="leave" label="请假" width="80" />
        <el-table-column prop="total" label="总次数" width="90" />
        <el-table-column label="出勤率" min-width="200">
          <template #default="{ row }">
            <div v-if="row.total === 0" class="rate-cell">
              <span class="rate-text" style="color: var(--sc-muted)">—</span>
            </div>
            <div v-else class="rate-cell">
              <el-progress class="rate-bar" :percentage="percent(row.rate)" :stroke-width="8" :show-text="false"
                           :color="rateColor(row.rate)" />
              <span class="rate-text">{{ percent(row.rate) }}%</span>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <div class="mobile-attendance-list">
        <div v-for="r in rows" :key="r.courseId" class="mobile-attendance-card">
          <div class="ma-head">
            <b>{{ r.courseName }}</b>
            <span v-if="r.total === 0" style="color: var(--sc-muted)">—</span>
            <span v-else>{{ percent(r.rate) }}%</span>
          </div>
          <div class="ma-meta">出勤 {{ r.present }} · 缺勤 {{ r.absent }} · 请假 {{ r.leave }} · 共 {{ r.total }} 次</div>
          <el-progress v-if="r.total > 0" :percentage="percent(r.rate)" :stroke-width="6" :show-text="false" :color="rateColor(r.rate)" />
          <div v-else style="height: 6px; background: var(--sc-border); border-radius: 3px;"></div>
        </div>
      </div>
      <div v-if="!rows.length && !loading" class="mobile-empty">
        <el-empty description="暂无考勤记录" />
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { attendanceApi } from '../../api'

const rows = ref([])
const loading = ref(false)

const totalTimes = computed(() => rows.value.reduce((s, r) => s + (Number(r.total) || 0), 0))
const totalPresent = computed(() => rows.value.reduce((s, r) => s + (Number(r.present) || 0), 0))
const overallRate = computed(() => totalTimes.value
  ? `${Math.round(totalPresent.value / totalTimes.value * 100)}%`
  : '--')

function percent(rate) {
  const n = Number(rate)
  if (!Number.isFinite(n)) return 0
  return Math.min(100, Math.max(0, Math.round(n * 100)))
}

function rateColor(rate) {
  const n = Number(rate) || 0
  if (n >= 0.9) return 'var(--sc-success)'
  if (n >= 0.7) return 'var(--sc-warning)'
  return 'var(--sc-danger)'
}

async function load() {
  loading.value = true
  try {
    rows.value = (await attendanceApi.mine()) || []
  } catch {
    rows.value = []
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.stat-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 16px; margin-bottom: 16px; }
.stat-card :deep(.el-card__body) { display: flex; flex-direction: column; gap: 6px; padding: 18px 20px; }
.stat-label { color: var(--sc-muted); font-size: 12px; }
.stat-value {
  font-family: var(--sc-font-serif); font-size: 30px; font-weight: 600;
  color: var(--sc-text); line-height: 1.2;
}
.stat-card.accent { background: var(--sc-primary-soft); }
.stat-card.accent .stat-value { color: var(--sc-primary); }
.card-head { display: flex; justify-content: space-between; align-items: center; }
.rate-cell { display: flex; align-items: center; gap: 10px; }
.rate-bar { flex: 1; min-width: 80px; }
.rate-text { width: 44px; text-align: right; color: var(--sc-muted); font-size: 12px; }
.mobile-attendance-list, .mobile-empty { display: none; }
.mobile-attendance-card { padding: 12px 0; border-top: 1px solid var(--sc-border); }
.mobile-attendance-card:first-child { border-top: 0; }
.ma-head { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; }
.ma-head b { font-family: var(--sc-font-serif); font-size: 13px; color: var(--sc-text); font-weight: 600; }
.ma-head span { color: var(--sc-text); font-size: 13px; white-space: nowrap; }
.ma-meta { margin: 3px 0 8px; color: var(--sc-faint); font-size: 12px; }
@media (max-width: 760px) {
  .stat-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
  .stat-card.accent { grid-column: span 2; }
  .attendance-table { display: none; }
  .mobile-attendance-list, .mobile-empty { display: block; }
}
</style>
