<template>
  <div class="sc-view">
    <header class="sc-page-head">
      <div>
        <h1 class="sc-page-title">考勤管理</h1>
        <p class="sc-page-sub">按课程与上课日期点名，未单独标记的学生默认按出勤提交。</p>
      </div>
    </header>

    <el-card shadow="never" class="filter-card">
      <div class="filter-row">
        <el-select v-model="courseId" placeholder="选择本人授课课程" style="width: 260px" clearable filterable :disabled="saving" aria-label="授课课程"
                   @change="onCourseChange">
          <el-option v-for="c in courses" :key="c.id" :label="`${c.name}(${c.semester})`" :value="c.id" />
        </el-select>
        <el-select v-if="managed" :model-value="chosen" placeholder="选择实际课次" aria-label="实际课次" :disabled="saving" style="width:320px" @change="pick">
          <el-option v-for="x in available" :key="x.date+x.section" :value="x.date+x.section"
                     :label="x.date+' · '+x.section+' 节 · '+x.room+' · V'+x.version"/>
        </el-select>
        <el-date-picker v-else v-model="attendDate" type="date" value-format="YYYY-MM-DD" placeholder="上课日期"
                        :clearable="false" style="width: 158px" :disabled="saving" />
        <el-input v-if="!managed" v-model="section" aria-label="节次" :disabled="saving" maxlength="20" placeholder="节次，如 1-2" style="width: 130px" />
        <el-button type="primary" :disabled="loading || !rows.length || rosterError" :loading="saving" @click="submit">
          {{ hasSaved ? '保存修改' : '提交本节点名' }}
        </el-button>
      </div>
    </el-card>

    <el-card shadow="never" class="roster-card">
      <template #header>
        <div class="card-head">
          <span>{{ selectedCourse ? selectedCourse.name + ' · ' + attendDate + ' · 第 ' + section + ' 节' : '点名名单' }}</span>
          <span v-if="rows.length" class="count-hint">出勤 {{ counts.present }} · 缺勤 {{ counts.absent }} · 请假 {{ counts.leave }}</span>
        </div>
      </template>
      <el-alert v-if="rosterError" type="error" :closable="false" title="本节名单加载失败"><el-button link @click="loadRoster">重试</el-button></el-alert>
      <div v-else-if="courseId && section.trim()" v-loading="loading" class="roster">
        <div v-if="rows.length" class="roster-head" aria-hidden="true"><span>姓名</span><span>学号</span><span>出勤状态</span></div>
        <ul v-if="rows.length" aria-label="点名名单">
          <li v-for="row in rows" :key="row.studentId" class="roster-row">
            <strong>{{ row.studentName }}</strong><span class="student-no">{{ row.studentNo }}</span>
            <el-radio-group :disabled="saving" :aria-label="row.studentName + '的出勤状态'" v-model="row.status" class="status-group">
              <el-radio value="present">出勤</el-radio>
              <el-radio value="absent">缺勤</el-radio>
              <el-radio value="leave">请假</el-radio>
            </el-radio-group>
          </li>
        </ul>
        <el-empty v-else-if="!loading" description="该课程暂无选课学生" />
      </div>
      <el-empty v-else :description="courseId ? '请先填写节次' : '请先选择课程'" />
    </el-card>

    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <span>本课程出勤统计</span>
          <el-button v-if="courseId" link type="primary" :loading="statsLoading" @click="loadStats">刷新</el-button>
        </div>
      </template>
      <el-table v-if="courseId" :data="stats" v-loading="statsLoading" style="width: 100%"
                empty-text="暂无考勤记录">
        <el-table-column prop="studentNo" label="学号" width="130" />
        <el-table-column prop="studentName" label="姓名" width="120" />
        <el-table-column prop="present" label="出勤" width="80" />
        <el-table-column prop="absent" label="缺勤" width="80" />
        <el-table-column prop="leave" label="请假" width="80" />
        <el-table-column prop="total" label="总次数" width="90" />
        <el-table-column label="出勤率" min-width="200">
          <template #default="{ row }">
            <span v-if="!Number(row.total)">—</span>
            <div v-else class="rate-cell">
              <el-progress class="rate-bar" :percentage="percent(row.rate)" :stroke-width="8" :show-text="false"
                           :color="rateColor(row.rate)" />
              <span class="rate-text">{{ percent(row.rate) }}%</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column min-width="1" />
      </el-table>
      <el-empty v-else description="请先选择课程" />
    </el-card>
  </div>
</template>

<script setup>
import { computed, ref, watch, onMounted } from 'vue'
import { sectionRange } from '../../utils/schedule'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { CURRENT_SEMESTER } from '../../utils/semester'
import request from '../../api'
import { courseApi, attendanceApi } from '../../api'

const route = useRoute()
const courses = ref([])
const courseId = ref(null)
const attendDate = ref(today())
const section = ref('1-2')
const rows = ref([])
const stats = ref([])
const loading = ref(false)
const statsLoading = ref(false)
const saving = ref(false)

function pad(n) {
  return String(n).padStart(2, '0')
}

// 用本地时间拼 YYYY-MM-DD，避免 toISOString 的 UTC 偏移把日期算错一天
function today() {
  const d = new Date()
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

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

const selectedCourse = computed(() => courses.value.find(c => c.id === courseId.value))
const calendar=ref(null)
const managed=computed(()=>calendar.value?.terms.length && selectedCourse.value?.semester===CURRENT_SEMESTER)
const available=computed(()=>calendar.value?.lessons.filter(x=>x.courseId===courseId.value) || [])
const chosen=computed(()=>attendDate.value+section.value)
function pick(key) {
  const item=available.value.find(x=>x.date+x.section===key)
  attendDate.value=item?.date || ''
  section.value=item?.section || ''
}
const counts = computed(() => {
  const result = { present: 0, absent: 0, leave: 0 }
  for (const row of rows.value) result[row.status]++
  return result
})
const hasSaved = ref(false)
const rosterError = ref(false)
let rosterRequest = 0
let statsRequest = 0

async function loadRoster() {
  const request = ++rosterRequest
  rows.value = []
  hasSaved.value = false
  rosterError.value = false
  loading.value = Boolean(courseId.value && attendDate.value && section.value.trim())
  if (!loading.value) return
  try {
    const list = await attendanceApi.byCourse(courseId.value, attendDate.value, section.value.trim())
    if (request !== rosterRequest) return
    // 较旧的服务按整日回填，不能用其他节次的名单提交。
    if (list.some(r => r.status && r.section !== section.value.trim())) {
      rosterError.value = true
      return
    }
    hasSaved.value = list.some(r => r.status)
    rows.value = list.map(r => ({ ...r, status: r.status || 'present' }))
  } catch {
    if (request === rosterRequest) rosterError.value = true
  } finally {
    if (request === rosterRequest) loading.value = false
  }
}

async function loadStats() {
  const request = ++statsRequest
  stats.value = []
  statsLoading.value = Boolean(courseId.value)
  if (!statsLoading.value) return
  try {
    const result = await attendanceApi.stats(courseId.value)
    if (request === statsRequest) stats.value = result || []
  } catch { /* 统一拦截器提示统计读取失败 */
  } finally {
    if (request === statsRequest) statsLoading.value = false
  }
}

function onCourseChange() {
  if (managed.value) {
    const item=available.value.find(x=>x.date>=today()) || available.value.at(-1)
    return pick(item ? item.date+item.section : '')
  }
  const course = selectedCourse.value
  section.value = course?.sectionStart
    ? sectionRange(course.sectionStart, course.sectionEnd || course.sectionStart)
    : ''
}

watch([courseId, attendDate, section], loadRoster)
watch(courseId, loadStats)

async function submit() {
  if (saving.value || loading.value || rosterError.value || !rows.value.length) return
  const records = rows.value.filter(r => r.status).map(r => ({ studentId: r.studentId, status: r.status, remark: r.remark }))
  if (!records.length) {
    ElMessage.warning('名单为空，无需提交')
    return
  }
  saving.value = true
  try {
    const affected = await attendanceApi.sign({
      courseId: courseId.value,
      attendDate: attendDate.value,
      section: section.value.trim(),
      records
    })
    ElMessage.success(`已保存 ${affected ?? records.length} 条考勤`)
    await Promise.all([loadRoster(), loadStats()])
  } catch { /* 拦截器提示 */ }
  saving.value = false
}

onMounted(async () => {
  // 只列出本人授课课程；管理员会拿到全部
  calendar.value=await request.get('/calendar/mine')
  courses.value = (await courseApi.mine()) || []
  const course = courses.value.find(c => String(c.id) === route.query.courseId)
  if (course) {
    courseId.value = course.id
    onCourseChange()
    if (typeof route.query.section === 'string') section.value = route.query.section
    if (typeof route.query.date === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(route.query.date)) attendDate.value = route.query.date
  }
})
</script>

<style scoped>
.filter-card { margin-bottom: 16px; }
.filter-row { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
.roster-card { margin-bottom: 16px; }
.card-head { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.count-hint { color: var(--sc-muted); font-family: var(--sc-font-sans); font-size: 12px; font-weight: 400; }
.roster { min-height: 64px; }
.roster ul { margin: 0; padding: 0; list-style: none; }
.roster-head, .roster-row { display: grid; grid-template-columns: minmax(100px, 150px) minmax(110px, 150px) 1fr; gap: 12px; align-items: center; padding: 8px 12px; }
.roster-head { color: var(--sc-muted); background: var(--sc-surface-2); font-size: 13px; }
.roster-row + .roster-row { border-top: 1px solid var(--sc-border); }
.student-no { color: var(--sc-muted); font-variant-numeric: tabular-nums; }
.rate-cell { display: flex; align-items: center; gap: 10px; }
.rate-bar { flex: 1; min-width: 80px; }
.rate-text { width: 44px; text-align: right; color: var(--sc-muted); font-size: 12px; }
@media (max-width: 760px) {
  .filter-row > * { flex: 1 1 140px; width: auto !important; }
  .roster-head { display: none; }
  .roster-row { grid-template-columns: 1fr auto; padding: 10px 0; gap: 4px 12px; }
  .roster-row strong { overflow-wrap: anywhere; }
  .status-group { grid-column: 1 / -1; display: grid; grid-template-columns: repeat(3, 1fr); }
  .status-group :deep(.el-radio) { margin: 0; min-height: 44px; }
}
</style>
