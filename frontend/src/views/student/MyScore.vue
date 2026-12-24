<template>
  <div class="sc-view">
    <header class="sc-page-head"><h1 class="sc-page-title">成绩与绩点</h1></header>
    <el-card shadow="never" class="gpa-card">
      <div class="gpa-left">
        <div class="gpa-num">{{ gpa }}</div>
        <div class="gpa-label">平均绩点 (GPA)</div>
      </div>
      <div class="gpa-right">
        <el-statistic title="已公布成绩课程" :value="scoredCount" />
        <el-statistic title="已修学分（及格）" :value="totalCredit" />
        <el-statistic title="最高分" :value="maxScore" />
      </div>
    </el-card>

    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <span>成绩明细</span>
          <el-button type="primary" plain size="small" @click="refresh">刷新</el-button>
        </div>
      </template>
      <el-table class="score-table" :data="rows" v-loading="loading">
        <el-table-column prop="courseName" label="课程" min-width="140" />
        <el-table-column prop="credit" label="学分" width="80" />
        <el-table-column prop="score" label="成绩" width="100">
          <template #default="{ row }">
            <span v-if="row.score !== null && row.score !== undefined">{{ row.score }}</span>
            <el-tag v-else type="info" size="small">未出</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="绩点" width="90">
          <template #default="{ row }">
            {{ row.score != null ? point(row.score) : '-' }}
          </template>
        </el-table-column>
        <el-table-column label="成绩类型" width="110">
          <template #default="{ row }">
            {{ typeText(row.scoreType) }}
          </template>
        </el-table-column>
        <el-table-column prop="selectTime" label="选课时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.selectTime) }}</template>
        </el-table-column>
      </el-table>

      <div class="mobile-score-list">
        <div v-for="r in rows" :key="r.id" class="mobile-score-card">
          <div class="ms-head"><b>{{ r.courseName }}</b><span>{{ r.credit }} 学分</span></div>
          <div class="ms-meta">{{ typeText(r.scoreType) }} · {{ formatDateTime(r.selectTime) }}</div>
          <div class="ms-values">
            <span>成绩 <b>{{ r.score !== null && r.score !== undefined ? r.score : '未出' }}</b></span>
            <span>绩点 <b>{{ r.score !== null && r.score !== undefined ? point(r.score) : '-' }}</b></span>
          </div>
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { selectionApi, courseApi } from '../../api'
import { useSelfStudent } from '../../composables/useSelf'
import { formatDateTime } from '../../utils/format'
import { ElMessage } from 'element-plus'

const rows = ref([])
const gpa = ref('-')
const scoredCount = ref(0)
const totalCredit = ref(0)
const maxScore = ref('-')
const loading = ref(false)
const { load: loadSelf } = useSelfStudent()
const student = ref(null)

function typeText(t) {
  return { normal: '正常', retake: '补考', rebuild: '重修' }[t] || t || '-'
}

// 绩点换算,与后端规则一致(十档)
function point(score) {
  if (score >= 90) return 4.0
  if (score >= 85) return 3.7
  if (score >= 82) return 3.3
  if (score >= 78) return 3.0
  if (score >= 75) return 2.7
  if (score >= 72) return 2.3
  if (score >= 68) return 2.0
  if (score >= 64) return 1.5
  if (score >= 60) return 1.0
  return 0
}

async function refresh() {
  if (!student.value) return
  loading.value = true
  const [selections, courses] = await Promise.all([
    selectionApi.list(student.value.id),
    courseApi.list()
  ])
  const courseMap = new Map((courses || []).map(c => [c.id, c]))
  const all = (selections || []).filter(s => s.status === 1)
  rows.value = all
    .map(s => ({ ...s, courseName: courseMap.get(s.courseId)?.name || `课程#${s.courseId}`,
                 credit: courseMap.get(s.courseId)?.credit }))
    .sort((a, b) => (b.score || 0) - (a.score || 0))
  const scored = rows.value.filter(r => r.score !== null && r.score !== undefined)
  const passed = scored.filter(r => r.score >= 60)
  scoredCount.value = scored.length
  // 已修学分只算及格课程；在修/未出成绩/不及格不计入
  totalCredit.value = passed.reduce((s, r) => s + (r.credit || 0), 0)
  maxScore.value = scored.length ? Math.max(...scored.map(r => r.score)) : '-'
  const g = await selectionApi.gpa(student.value.id)
  gpa.value = g ? Number(g).toFixed(2) : '-'
  loading.value = false
}

onMounted(async () => {
  student.value = await loadSelf()
  if (!student.value) return ElMessage.warning('当前账号未关联学生档案')
  refresh()
})
</script>

<style scoped>
.gpa-card { margin-bottom: 16px; background: var(--sc-primary-soft); }
.gpa-card :deep(.el-card__body) { display: flex; justify-content: space-between; align-items: center; }
.gpa-left { text-align: left; padding: 8px 30px; }
.gpa-num { font-family: var(--sc-font-sans); font-size: 46px; font-weight: 600;
  color: var(--sc-primary); line-height: 1.15; }
.gpa-label { color: var(--sc-muted); margin-top: 4px; font-size: 12px; }
.gpa-right { display: flex; gap: 60px; align-items: center; padding-right: 30px; }
.card-head { display: flex; justify-content: space-between; align-items: center; }
.mobile-score-list { display: none; }
.mobile-score-card { padding: 12px 0; border-top: 1px solid var(--sc-border); }
.ms-head { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; }
.ms-head b { font-family: var(--sc-font-serif); font-size: 13px; color: var(--sc-text); font-weight: 600; }
.ms-head span { color: var(--sc-muted); font-size: 12px; white-space: nowrap; }
.ms-meta { margin-top: 3px; color: var(--sc-faint); font-size: 12px; }
.ms-values { margin-top: 8px; display: flex; gap: 24px; color: var(--sc-muted); font-size: 12px; }
.ms-values b { margin-left: 5px; font-family: var(--sc-font-serif); font-size: 16px; color: var(--sc-text); }
@media (max-width: 760px) {
  .score-table { display: none; }
  .mobile-score-list { display: block; }
}
@media (max-width: 760px) {
  .gpa-card :deep(.el-card__body) { flex-direction: column; align-items: flex-start; gap: 18px; }
  .gpa-left { padding: 0; text-align: left; }
  .gpa-right { gap: 24px; flex-wrap: wrap; padding-right: 0; }
}
</style>
