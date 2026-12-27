<template>
  <div class="sc-view">
    <header class="sc-page-head">
      <h1 class="sc-page-title">{{ pageTitle }}</h1>
      <el-select v-model="semester" style="width:200px" @change="load">
        <el-option v-for="option in SEMESTER_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
      </el-select>
    </header>

    <el-alert v-if="loadError" type="error" :closable="false" title="课表加载失败，请刷新重试" style="margin-bottom:16px" />

    <div class="calendar-tools" v-if="terms.length && !loadError">
      <el-select v-model="week" aria-label="实际教学周" style="width:240px" @change="selectFirst">
        <el-option v-for="w in weeks" :key="w.date" :value="w.date" :label="w.label"/>
      </el-select>
      <span>{{ terms.map(t=>t.campus+' V'+t.version).join(' · ') }}</span>
      <el-button plain @click="load">刷新课表</el-button>
      <CalendarReview v-if="isAdmin" :terms="terms" @published="refresh"/>
    </div>
    <!-- 周视图表格 -->
    <el-card v-if="!loadError" shadow="never" v-loading="loading" style="margin-bottom:20px">
      <template #header>
        <span class="week-heading">周视图</span><span class="day-heading">每日课表</span>
        <span style="margin-left:12px;color:var(--sc-muted);font-size:13px">{{ semester }}</span>
      </template>

      <div v-if="!loading && periods.length === 0 && unscheduled.length === 0" class="empty-hint">
        <el-empty :description="terms.length ? '本周暂无固定课次' : '本学期暂无课程安排'" />
      </div>

      <template v-else-if="periods.length">
      <div class="daily-view">
        <div class="days" role="group" aria-label="选择星期">
          <button v-for="day in WEEKDAYS" :key="day.val" type="button" :aria-pressed="selectedDay === day.val"
                  @click="selectedDay = day.val">{{ day.label }}</button>
        </div>
        <p v-if="!dayPeriods.length">当天没有已排定课程</p>
        <article v-for="p in dayPeriods" :key="p.course.id + ':' + p.start" class="daily-course">
          <small>{{ p.course.date }} 第 {{ sectionRange(p.start, p.end) }} 节 {{ blockTime(p.start, p.end) }}</small>
          <strong>{{ p.course.name }}</strong>
          <span v-if="p.course.source && p.course.source!==p.course.date">调自 {{ p.course.source }}</span>
          <span>{{ p.course.classroom || '教室待定' }}<template v-if="isAdmin"> · {{ teacherName(p.course) }}</template></span>
          <span v-if="p.concurrent > 1">同一时段 {{ p.concurrent }} 门课</span>
          <router-link v-if="canTakeAttendance" :to="attendanceLink(p)">本节点名</router-link>
        </article>
      </div>
      <div class="schedule-wrap">
        <table class="schedule-table">
          <thead>
            <tr>
              <th class="th-slot">节次</th>
              <th v-for="d in WEEKDAYS" :key="d.val" :class="{ today: d.val === todayWeekday && isCurrentWeek }">
                {{ d.label }}
                <span v-if="d.val === todayWeekday && isCurrentWeek" class="today-dot"></span>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="slot in slots" :key="slot.label">
              <td class="slot-label">{{ slot.label }}<br><small>{{ blockTime(slot.start, slot.end) }}</small></td>
              <td v-for="d in WEEKDAYS" :key="d.val" class="slot-cell">
                <small v-if="cell(d.val, slot).length > 1">同一时段 {{ cell(d.val, slot).length }} 门课</small>
                <div v-for="p in cell(d.val, slot)" :key="p.course.id + ':' + p.start" class="course-chip">
                  <small v-if="p.course.date">{{ p.course.date.slice(5) }} · 日历 V{{ p.course.version }}</small>
                  <div class="chip-name">{{ p.course.name }}</div>
                  <div class="chip-meta">第 {{ sectionRange(p.start, p.end) }} 节 · {{ p.course.classroom || '待定' }}</div>
                  <div v-if="p.course.source && p.course.source!==p.course.date" class="chip-meta">调自 {{ p.course.source }}</div>
                  <div v-if="isAdmin" class="chip-meta">{{ teacherName(p.course) }}</div>
                  <router-link v-if="canTakeAttendance" :to="attendanceLink(p)">本节点名</router-link>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      </template>
    </el-card>

    <!-- 未排课课程列表 -->
    <el-card v-if="unscheduled.length" shadow="never">
      <template #header><span>未排定时间的课程（{{ unscheduled.length }} 门）</span></template>
      <el-table :data="unscheduled" size="small">
        <el-table-column prop="name" label="课程名" min-width="150" />
        <el-table-column prop="credit" label="学分" width="70" />
        <el-table-column prop="scheduleTime" label="时间备注" width="150">
          <template #default="{ row }">{{ row.scheduleTime || '—' }}</template>
        </el-table-column>
        <el-table-column prop="classroom" label="教室" width="120">
          <template #default="{ row }">{{ row.classroom || '—' }}</template>
        </el-table-column>
        <el-table-column v-if="isAdmin" label="教师" width="100">
          <template #default="{ row }">{{ teacherName(row) }}</template>
        </el-table-column>
        <el-table-column prop="semester" label="学期" width="130" />
      </el-table>
    </el-card>
  </div>
</template>

<script setup>
import CalendarReview from '../components/CalendarReview.vue'
import request from '../api'
import { useRoute } from 'vue-router'
import { actualPeriod, mondayOf } from '../utils/schedule'
import { ref, computed, onMounted, watch } from 'vue'
import { coursePeriods, scheduleSlots, sectionRange } from '../utils/schedule'
import { CURRENT_SEMESTER, SEMESTER_OPTIONS } from '../utils/semester'
import { scheduleApi } from '../api/index'
import { getRole, ROLE } from '../utils/auth'

const WEEKDAYS = [
  { val: 1, label: '周一' },
  { val: 2, label: '周二' },
  { val: 3, label: '周三' },
  { val: 4, label: '周四' },
  { val: 5, label: '周五' },
  { val: 6, label: '周六' },
  { val: 7, label: '周日' },
]

const SLOTS = [
  { label: '第1-2节', desc: '08:00-09:40', start: 1 },
  { label: '第3-4节', desc: '10:00-11:40', start: 3 },
  { label: '第5-6节', desc: '14:00-15:40', start: 5 },
  { label: '第7-8节', desc: '16:00-17:40', start: 7 },
  { label: '第9-10节', desc: '19:00-20:40', start: 9 },
]

const role = getRole()
const isAdmin = role === ROLE.ADMIN
const isTeacher = role === ROLE.TEACHER

const pageTitle = computed(() => {
  if (isAdmin) return '全部课表'
  if (isTeacher) return '授课课表'
  return '我的课表'
})

const semester = ref(CURRENT_SEMESTER)
const loading = ref(false)
const loadError = ref(false)
const courses = ref([])

// 今天是周几（1=周一）
const todayWeekday = computed(() => {
  const d = new Date().getDay()
  return d === 0 ? 7 : d
})

const selectedDay = ref(todayWeekday.value)
const entries = computed(() => courses.value.map(course => ({ course, times: coursePeriods(course) })))
const unscheduled = computed(() => entries.value.filter(e => !e.times.length).map(e => e.course))
const terms=ref([]), lessons=ref([]), week=ref(mondayOf(new Date()))
const isCurrentWeek=computed(()=>!terms.value.length || week.value===mondayOf(new Date()))
const weeks=computed(()=>{
  const dates=new Map()
  for (const t of terms.value) for (let i=0;i<t.weeks;i++){
    const d=new Date(t.monday+'T12:00:00')
    d.setDate(d.getDate()+i*7)
    const date=mondayOf(d)
    dates.set(date,{date,label:'第 '+(i+1)+' 周 · '+date+' 起'})
  }
  return [...dates.values()].sort((a,b)=>a.date.localeCompare(b.date))
})
function selectFirst(){ selectedDay.value=periods.value[0]?.day || 1 }
async function refresh(date){ week.value=mondayOf(date+'T12:00:00'); await load(); selectedDay.value=new Date(date+'T12:00:00').getDay()||7 }
const route=useRoute()
watch(()=>route.query.reminder,load)
const periods = computed(() => terms.value.length ? lessons.value.filter(x=>mondayOf(x.date+'T12:00:00')===week.value).map(actualPeriod) : entries.value.flatMap(({ course, times }) => times.map(p => ({ ...p, course }))))
const slots = computed(() => scheduleSlots(periods.value))
const dayPeriods = computed(() => {
  const day = periods.value.filter(p => p.day === selectedDay.value).sort((a, b) => a.start - b.start)
  return day.map(p => ({
    ...p, concurrent: Math.max(...slots.value.filter(s => p.start <= s.end && p.end >= s.start)
      .map(s => cell(p.day, s).length))
  }))
})

function cell(day, slot) {
  return periods.value.filter(p => p.day === day && p.start <= slot.end && p.end >= slot.start)
}

function blockTime(start, end) {
  return end === start + 1 ? SLOTS.find(s => s.start === start)?.desc || '' : ''
}

const canTakeAttendance = computed(() => isTeacher && semester.value === CURRENT_SEMESTER)
function attendanceLink(period) {
  const date = new Date()
  date.setDate(date.getDate() - (date.getDay() || 7) + period.day)
  return { path: '/teacher/attendance', query: {
    courseId: period.course.id, section: sectionRange(period.start, period.end), date: period.course.date || date.toLocaleDateString('sv-SE')
  } }
}



// 教师名映射（后端返回 teacherId，显示时暂用 teacherId；有需要可扩展）
function teacherName(course) {
  return course.teacherName || (course.teacherId ? `教师#${course.teacherId}` : '—')
}

const calendarApi=()=>request.get('/calendar/mine')
let latestRequest = 0
async function load() {
  const request = ++latestRequest
  loading.value = true
  loadError.value = false
  try {
    const [list,calendar] = await Promise.all([scheduleApi.mine(semester.value),
      semester.value===CURRENT_SEMESTER ? calendarApi() : {terms:[],lessons:[]}])
    if (request === latestRequest) {
      courses.value=list || []
      terms.value=calendar.terms
      lessons.value=calendar.lessons
      if (terms.value.length && !weeks.value.some(w=>w.date===week.value)) week.value=weeks.value[0].date
    }
  } catch {
    if (request !== latestRequest) return
    loadError.value = true
    courses.value = []
  } finally {
    if (request === latestRequest) loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.calendar-tools{display:flex;gap:12px;align-items:center;flex-wrap:wrap;margin:0 0 16px;font-size:13px;color:var(--sc-muted)}
.sc-page-head {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 20px;
  flex-wrap: wrap;
}
.sc-page-title { font-size: 22px; font-weight: 700; margin: 0; }

.schedule-wrap { overflow-x: auto; }

.schedule-table {
  width: 100%;
  border-collapse: collapse;
  min-width: 680px;
  font-size: 13px;
}

.schedule-table th,
.schedule-table td {
  border: 1px solid var(--sc-border);
  padding: 6px 4px;
  text-align: center;
  vertical-align: top;
}

.schedule-table thead th {
  background: var(--sc-surface-2, #f5f5f5);
  font-weight: 600;
  font-size: 13px;
  position: relative;
}

.schedule-table thead th.today {
  color: var(--sc-primary);
}

.today-dot {
  display: inline-block;
  width: 5px; height: 5px;
  border-radius: 50%;
  background: var(--sc-primary);
  margin-left: 4px;
  vertical-align: middle;
}

.th-slot { width: 72px; }

.slot-label {
  background: var(--sc-surface-2, #f5f5f5);
  font-weight: 600;
  white-space: nowrap;
  font-size: 12px;
  color: var(--sc-muted);
}

.slot-label small { font-weight: 400; }

.slot-cell {
  min-width: 100px;
  min-height: 60px;
  padding: 4px;
}

.course-chip {
  border-radius: 6px;
  padding: 6px 8px;
  margin-bottom: 4px;
  text-align: left;
  font-size: 12px;
  line-height: 1.5;
}

.chip-name {
  font-weight: 600;
  font-size: 12px;
  word-break: break-all;
}

.chip-meta {
  color: var(--sc-muted);
  font-size: 11px;
}

.empty-hint {
  padding: 40px 0;
  display: flex;
  justify-content: center;
}

.day-heading, .daily-view { display: none; }
.days { display: grid; grid-template-columns: repeat(7, 1fr); gap: 3px; }
.days button { padding: 8px 0; border: 0; border-radius: 5px; background: var(--sc-surface-2); color: var(--sc-text); }
.days button[aria-pressed=true] { background: var(--sc-primary); color: white; }
.daily-course { margin-top: 12px; padding: 12px; display: grid; gap: 4px; border-radius: 6px; }
.course-chip a, .daily-course a { color: var(--sc-primary); text-decoration: underline; }

@media (max-width: 760px) {
  .schedule-wrap, .week-heading { display: none; }
  .daily-view, .day-heading { display: block; }
  .day-heading { display: inline; }
  .schedule-table { font-size: 11px; }
  .slot-label { font-size: 11px; }
  .chip-name { font-size: 11px; }
  .chip-meta { display: none; }
}
.daily-course, .course-chip { background: #eff3f7; border-left: 3px solid #8da5be; }
</style>
