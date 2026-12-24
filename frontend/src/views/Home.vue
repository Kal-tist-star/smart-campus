<template>
  <div class="home-page" v-loading="loading">
    <section v-if="loadFailed" class="paper-panel load-error" role="alert">
      <strong>工作台数据未能载入</strong>
      <el-button @click="loadHome">重新加载</el-button>
    </section>
    <template v-else-if="!loading">
    <el-alert v-if="role === ROLE.STUDENT && !student"
              title="当前账号未关联学生档案，请联系教务管理人员。"
              type="warning" :closable="false" show-icon class="home-alert" />

    <header class="campus-banner" :class="{ compact: role === ROLE.STUDENT }">
      <CampusLeaves class="banner" :paused="paused" />
      <MotionToggle v-model="paused" />
      <div class="banner-copy">
        <div class="banner-date"><el-icon><Calendar /></el-icon>{{ todayMonthDay }} {{ todayWeek }}<span>·</span>{{ termLabel }}</div>
        <h1>{{ isCounselor ? '辅导员工作台' : role === ROLE.STUDENT ? '学习工作台' : role === ROLE.TEACHER ? '教学工作台' : '教务工作台' }}</h1>
        <p v-if="role !== ROLE.STUDENT">{{ heroText }}</p>
        <div class="hero-actions">
          <router-link v-if="role === ROLE.STUDENT" to="/courses" class="banner-action">课程与选课 <el-icon><Right /></el-icon></router-link>
          <router-link v-for="action in role === ROLE.STUDENT ? [] : heroActions" :key="action.path" :to="action.path"
                       class="banner-action" :class="{ secondary: !action.primary }">{{ action.label }} <el-icon><Right /></el-icon></router-link>
        </div>
      </div>
    </header>
    <template v-if="role === ROLE.STUDENT && student">
      <section class="home-stats student-stats" aria-label="学业概览">
        <article class="home-stat">
          <div class="stat-top"><el-icon><Medal /></el-icon><span>平均绩点</span></div>
          <div class="stat-value">{{ gpaText }}</div>
          <div class="stat-foot">按学分加权计算</div>
        </article>
        <article class="home-stat">
          <div class="stat-top"><el-icon><Notebook /></el-icon><span>本学期已选</span></div>
          <div class="stat-value">{{ totalCredit }} <small>/ 30 学分</small></div>
          <div class="stat-bar"><i :style="{ width: Math.min(100, totalCredit / 30 * 100) + '%' }"></i></div>
        </article>
        <article class="home-stat">
          <div class="stat-top"><el-icon><Checked /></el-icon><span>已修学分</span></div>
          <div class="stat-value">{{ earnedCredit }}</div>
          <div class="stat-foot">{{ scoredCount }} 门已出成绩</div>
        </article>
        <router-link class="home-stat" to="/ai?requests=1">
          <div class="stat-top"><el-icon><DocumentChecked /></el-icon>待审批申请</div>
          <div class="stat-value">{{ pending.length }} <small>份 ↗</small></div>
          <div class="stat-foot">查看全部申请</div>
        </router-link>
      </section>

      <section class="home-grid">
        <div class="paper-panel schedule-panel">
          <div class="panel-head">
            <div class="panel-title"><el-icon><Calendar /></el-icon>本周课表</div>
            <span class="panel-sub">{{ weekDays[0].date }} - {{ weekDays[weekDays.length - 1].date }} · {{ selectedCourses.length }} 门课</span>
          </div>
          <div class="day-agenda">
            <div class="day-picker" role="group" aria-label="选择课表日期">
              <button v-for="(name, i) in dayNames" :key="name" :aria-pressed="selectedDay === i + 1 && !showWeek"
                      @click="selectedDay = i + 1; showWeek = false">{{ name }}</button>
            </div>
            <div v-if="!showWeek">
              <p v-if="!daySessions.length" class="section-info">{{ dayNames[selectedDay - 1] }}没有已排定课程。</p>
              <div v-for="entry in daySessions" :key="(entry.course.id || entry.course.courseId) + '-' + entry.start" class="day-session">
                <span>第 {{ entry.start }}–{{ entry.end }} 节</span>
                <router-link v-if="entry.recommended" :to="courseLink(entry.course)">{{ entry.course.name }} · 空档可选 ↗</router-link>
                <b v-else>{{ entry.course.name }}</b>
              </div>
            </div>
            <button class="table-link week-switch" :aria-expanded="showWeek" @click="showWeek = !showWeek">
              {{ showWeek ? '返回单日课序' : '展开完整周课表' }}
            </button>
          </div>
          <div class="tt-wrap" :class="{ 'show-week': showWeek }">
            <div class="tt-grid" :style="{ '--day-count': weekDays.length }">
              <div class="tt-corner"></div>
              <div v-for="day in weekDays" :key="day.name" class="tt-head"
                   :class="{ today: day.today }">
                <b>{{ day.name }}</b><span>{{ day.date }}</span>
              </div>
              <template v-for="(row, r) in timetable" :key="r">
                <div class="tt-time">{{ slots[r].label }}</div>
                <div v-for="(cell, c) in row" :key="c" class="tt-cell">
                  <template v-for="entry in cell" :key="(entry.course.id || entry.course.courseId) + '-' + entry.start + '-' + entry.end">
                    <router-link v-if="entry.recommended" :to="courseLink(entry.course)" class="course-block recommend">
                      <b>{{ entry.course.name }}</b>
                      <span>空档可选 · {{ entry.course.credit }} 学分</span>
                    </router-link>
                    <div v-else class="course-block" :class="{ pending: entry.course.pending, today: weekDays[c].today }">
                      <b>{{ entry.course.name }}</b>
                      <span>第 {{ entry.start }}–{{ entry.end }} 节</span>
                      <span v-if="entry.course.classroom">{{ entry.course.classroom }}</span>
                      <em v-if="entry.course.pending">审批中</em>
                    </div>
                  </template>
                </div>
              </template>
            </div>
            <div class="tt-legend">
              <span><i class="ink"></i>已选课程</span>
              <span><i class="brown"></i>待审批</span>
              <span><i class="dash"></i>空档可选</span>
            </div>
            <p v-if="recommendationFailed" class="section-info">暂时无法加载空档可选课程。 <button class="table-link" @click="loadRecommendations">重试</button></p>
            <p v-else-if="recommendedCourse" class="section-info">{{ recommendedCourse.name }} · {{ recommendedCourse.reason }}。<router-link :to="courseLink(recommendedCourse)">查看课程</router-link></p>
            <div class="tt-mobile-hint">左右滑动查看完整课表</div>
          </div>
        </div>

        <div class="side-col agenda">
          <article class="agenda-course">
            <div class="agenda-meta">
              <strong><el-icon><Clock /></el-icon>{{ nextSessionLabel }}</strong>
              <label v-if="todayPeriods.length">今日进度
                <select v-model.number="periodDone" aria-label="今日已上完的节次" @change="savePeriod">
                  <option :value="0">按全天课序</option>
                  <option v-for="end in todayPeriods" :key="end" :value="end">已上完第 {{ end }} 节</option>
                </select>
              </label>
            </div>
            <template v-if="nextSession">
              <h2>{{ nextSession.course.name }}</h2>
              <p>{{ nextSession.dayLabel }} · 第 {{ nextSession.start }}–{{ nextSession.end }} 节 · {{ nextSession.course.classroom || '教室待定' }}</p>
            </template>
            <template v-else>
              <h2>暂无已排定课程</h2>
              <p>{{ selectedCourses.length ? '可在课程明细核对尚未排定的时间。' : '本学期还没有选课。' }}</p>
            </template>
            <router-link to="/schedule" class="agenda-link">查看课表 <el-icon><Right /></el-icon></router-link>
          </article>
          <EventList compact embedded />
          <details v-if="pending.length" class="paper-panel requests">
            <summary>待审批申请 · {{ pending.length }} 份</summary>
            <router-link v-for="item in pending.slice(0, 2)" :key="item.id" :to="requestLink(item)" class="agenda-request">
              <span><b>{{ item.title }}</b><small>{{ item.currentApproverName || '等待审批' }}</small></span>
              <el-icon><ArrowRight /></el-icon>
            </router-link>
            <router-link to="/ai?requests=1" class="agenda-link">查看全部申请 →</router-link>
          </details>
          <div class="paper-panel ai-panel">
            <div class="panel-head ai-head">
              <div class="panel-title"><el-icon><MagicStick /></el-icon>AI 助手</div>
            </div>
            <p class="ai-text">{{ aiSummary }}</p>
            <details class="ai-list">
              <summary>快捷服务</summary>
              <button v-for="item in aiItems" :key="item.title" class="ai-item" @click="handleAiItem(item)">
                <span class="ai-item-icon"><el-icon><component :is="aiIcon(item.type)" /></el-icon></span>
                <span class="ai-item-main">
                  <b>{{ item.title }}</b>
                  <span>{{ item.desc }}</span>
                </span>
                <el-icon class="ai-chev"><ArrowRight /></el-icon>
              </button>
            </details>
            <form class="ai-ask" @submit.prevent="openAi(question.trim())">
              <input v-model="question" aria-label="向 AI 助手提问" placeholder="问问课程、成绩或办事流程…" />
              <button aria-label="前往智能助手"><el-icon><Right /></el-icon></button>
            </form>
          </div>
        </div>
      </section>

      <div class="paper-panel notice-panel campus-news">
        <div class="panel-head">
          <div class="panel-title"><el-icon><Bell /></el-icon>校园公告</div>
          <el-button link @click="$router.push('/notices')">查看全部</el-button>
        </div>
        <div v-if="notices.length" class="notice-list">
          <button v-for="n in notices.slice(0, 4)" :key="n.id" class="notice-row" @click="openNotice(n)">
            <span class="notice-dot" :class="{ student: n.targetType === 'STUDENT' }"></span>
            <span class="notice-main">
              <b>{{ n.title }}</b>
              <span>{{ formatDateTime(n.createTime) }} · {{ targetText(n.targetType) }}</span>
            </span>
          </button>
        </div>
        <p v-else-if="noticesFailed" class="section-info">公告加载失败。 <button class="table-link" @click="loadNotices">重试</button></p>
        <el-empty v-else description="暂无公告" :image-size="56" />
      </div>

      <section class="paper-panel course-panel">
        <div class="panel-head">
          <div class="panel-title"><el-icon><Notebook /></el-icon>我的课程</div>
          <span class="panel-sub">{{ selectedCourses.length }} 门 · {{ totalCredit }} 学分</span>
        </div>
        <table class="home-course-table">
          <thead>
            <tr>
              <th>课程</th>
              <th>学分</th>
              <th>上课时间</th>
              <th>状态</th>
              <th>成绩 / 操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="c in selectedCourses" :key="c.id">
              <td>
                <div class="course-name">
                  <span class="course-dot"></span>
                  <div><b>{{ c.name }}</b><small>{{ c.nature || '课程' }}</small></div>
                </div>
              </td>
              <td class="num">{{ c.credit }}</td>
              <td>{{ c.scheduleTime || '未排课' }}</td>
              <td>
                <span v-if="c.pending" class="status-tag amber">退课审批中</span>
                <span v-else-if="c.score !== null && c.score !== undefined" class="status-tag green">已出成绩</span>
                <span v-else class="status-tag gray">在修</span>
              </td>
              <td>
                <span v-if="c.score !== null && c.score !== undefined" class="score">{{ c.score }}</span>
                <button v-else-if="c.pending" class="table-link" @click="$router.push(requestLink(c.pending))">查看申请</button>
                <button v-else class="table-link" @click="$router.push(courseLink(c))">查看课程</button>
              </td>
            </tr>
            <tr v-if="selectedCourses.length === 0">
              <td colspan="5" class="empty-row">本学期还没有选课，去课程页看看吧</td>
            </tr>
          </tbody>
        </table>

        <div class="home-mobile-courses">
          <div v-for="c in selectedCourses" :key="c.id" class="hmc-row">
            <div class="hmc-main">
              <b>{{ c.name }}</b>
              <span>{{ c.credit }} 学分 · {{ c.scheduleTime || '未排课' }}</span>
            </div>
            <div class="hmc-side">
              <span v-if="c.pending" class="status-tag amber">退课审批中</span>
              <span v-else-if="c.score !== null && c.score !== undefined" class="status-tag green">已出成绩</span>
              <span v-else class="status-tag gray">在修</span>
              <span v-if="c.score !== null && c.score !== undefined" class="hmc-score">{{ c.score }}</span>
              <button v-else-if="c.pending" class="table-link" @click="$router.push(requestLink(c.pending))">查看申请</button>
              <button v-else class="table-link" @click="$router.push(courseLink(c))">查看课程</button>
            </div>
          </div>
          <el-empty v-if="selectedCourses.length === 0" description="本学期还没有选课" :image-size="48" />
        </div>
      </section>
    </template>

    <template v-else-if="role !== ROLE.STUDENT">
      <section class="home-stats">
        <article v-for="stat in roleStats" :key="stat.label" class="home-stat">
          <div class="stat-top">
            <el-icon><component :is="stat.icon" /></el-icon>
            <span>{{ stat.label }}</span>
          </div>
          <div class="stat-value">{{ stat.value }}</div>
          <div class="stat-foot">{{ stat.foot }}</div>
        </article>
      </section>

      <section v-if="role === ROLE.TEACHER" class="paper-panel pending-panel">
        <div class="panel-head">
          <div class="panel-title"><el-icon><Checked /></el-icon>待我审批</div>
          <el-button link @click="$router.push('/approvals')">进入审批中心</el-button>
        </div>
        <div v-if="pending.length" class="pending-list">
          <button v-for="p in pending.slice(0, 4)" :key="p.id" class="pending-row"
                  @click="$router.push(requestLink(p))">
            <span class="pending-type">{{ p.typeLabel }}</span>
            <span class="pending-title">{{ p.title }}</span>
            <span class="pending-student">{{ p.studentName }}</span>
            <el-icon><ArrowRight /></el-icon>
          </button>
        </div>
        <p v-else class="queue-empty"><el-icon><CircleCheck /></el-icon>暂无待审批申请</p>
      </section>

      <section class="quick-grid">
        <button v-for="q in quickEntries" :key="q.path" class="quick-card" @click="$router.push(q.path)">
          <span class="quick-icon"><el-icon><component :is="q.icon" /></el-icon></span>
          <span class="quick-main"><b>{{ q.title }}</b><span>{{ q.desc }}</span></span>
          <el-icon class="quick-arrow"><ArrowRight /></el-icon>
        </button>
      </section>

      <section class="paper-panel notice-panel wide-notice">
        <div class="panel-head">
          <div class="panel-title"><el-icon><Bell /></el-icon>最新公告</div>
          <el-button link @click="$router.push('/notices')">查看全部</el-button>
        </div>
        <div v-if="notices.length" class="notice-list">
          <button v-for="n in notices.slice(0, 4)" :key="n.id" class="notice-row" @click="openNotice(n)">
            <span class="notice-dot" :class="{ student: n.targetType === 'STUDENT' }"></span>
            <span class="notice-main">
              <b>{{ n.title }}</b>
              <span>{{ formatDateTime(n.createTime) }} · {{ targetText(n.targetType) }}</span>
            </span>
          </button>
        </div>
        <p v-else-if="noticesFailed" class="section-info">公告加载失败。 <button class="table-link" @click="loadNotices">重试</button></p>
            <el-empty v-else description="暂无公告" :image-size="56" />
      </section>
    </template>

    </template>
    <el-dialog v-model="detailVisible" :title="currentNotice?.title" width="min(620px, 95vw)">
      <div class="notice-meta">
        <el-tag size="small">{{ targetText(currentNotice?.targetType) }}</el-tag>
        <span>{{ formatDateTime(currentNotice?.createTime) }}</span>
      </div>
      <div class="notice-content">{{ currentNotice?.content }}</div>
    </el-dialog>
  </div>
</template>

<script setup>
import MotionToggle from '../components/MotionToggle.vue'
import CampusLeaves from '../components/CampusLeaves.vue'
import { computed, inject, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { aiApi, approvalApi, courseApi, dashboardApi, noticeApi, selectionApi } from '../api'
import { getRole, getUsername, ROLE } from '../utils/auth'
import { CURRENT_SEMESTER, SEMESTER_LABEL } from '../utils/semester'
import EventList from '../components/EventList.vue'
import request from '../api'
import { actualPeriod, mondayOf, coursePeriods, scheduleSlots } from '../utils/schedule'
import { formatDateTime } from '../utils/format'
import { useSelfStudent } from '../composables/useSelf'

const router = useRouter()
const role = getRole()
const isCounselor = inject('isCounselor', ref(false))
const username = getUsername()
const { load: loadSelf } = useSelfStudent()

const paused = ref(false)
const loading = ref(true)
const loadFailed = ref(false)
const noticesFailed = ref(false)
const recommendationFailed = ref(false)
const recommendations = ref([])
const student = ref(null)
const selections = ref([])
const courses = ref([])
const gpa = ref(null)
const pending = ref([])
const suggestions = ref([])
const notices = ref([])
const myCourses = ref([])
const history = ref([])
const summary = ref(null)
const detailVisible = ref(false)
const currentNotice = ref(null)

const currentDate = ref(new Date())
let dateTimer
const localDate = computed(() => currentDate.value.toLocaleDateString('sv-SE'))
const todayNumber = computed(() => currentDate.value.getDay() || 7)
const dayNames = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const selectedDay = ref(todayNumber.value)
const showWeek = ref(false)
watch(todayNumber, day => { selectedDay.value = day })
const todayWeek = computed(() => dayNames[todayNumber.value - 1])
const todayMonthDay = computed(() => currentDate.value.toLocaleDateString('zh-CN', { month: 'long', day: 'numeric' }))
const termLabel = SEMESTER_LABEL
const periodDone = ref(0)
const progressKey = 'sc_home_period:' + username
function restorePeriod() {
  try {
    const saved = JSON.parse(localStorage.getItem(progressKey) || 'null')
    periodDone.value = saved?.date === localDate.value ? Number(saved.period) || 0 : 0
  } catch { periodDone.value = 0 }
}
function savePeriod() {
  try { localStorage.setItem(progressKey, JSON.stringify({ date: localDate.value, period: periodDone.value })) } catch { /* 可继续使用当次进度 */ }
}
watch(localDate, restorePeriod, { immediate: true })

const weekDays = computed(() => {
  const monday = new Date(currentDate.value)
  monday.setDate(monday.getDate() - todayNumber.value + 1)
  const lastDay = Math.max(5, ...allPeriods.value.map(p => p.day))
  return dayNames.slice(0, lastDay).map((name, i) => {
    const date = new Date(monday)
    date.setDate(monday.getDate() + i)
    return { name, date: (date.getMonth() + 1) + '/' + date.getDate(), today: todayNumber.value === i + 1 }
  })
})

const courseMap = computed(() => new Map(courses.value.map((c) => [c.id, c])))
const pendingByCourse = computed(() => {
  const map = new Map()
  for (const p of pending.value) {
    const id = p.payload?.courseId
    if (id) map.set(Number(id), p)
  }
  return map
})
const selectedCourses = computed(() => selections.value
  .filter((s) => s.status === 1)
  .map((s) => {
    const c = courseMap.value.get(s.courseId)
    if (!c || c.semester !== CURRENT_SEMESTER) return null
    return { ...c, score: s.score, pending: pendingByCourse.value.get(c.id) }
  })
  .filter(Boolean))

const totalCredit = computed(() => selectedCourses.value.reduce((sum, c) => sum + (c.credit || 0), 0))
const earnedCredit = computed(() => selectedCourses.value
  .filter((c) => c.score !== null && c.score !== undefined && c.score >= 60)
  .reduce((sum, c) => sum + (c.credit || 0), 0))
const scoredCount = computed(() => selectedCourses.value
  .filter((c) => c.score !== null && c.score !== undefined).length)
const gpaText = computed(() => (gpa.value !== null && gpa.value !== undefined) ? Number(gpa.value).toFixed(2) : '—')

const recommendedCourse = computed(() => recommendations.value.find(c =>
  !pendingByCourse.value.has(c.courseId) && coursePeriods(c).length))
const actual=ref(null)
const selectedPeriods = computed(() => actual.value ? actual.value.filter(p=>mondayOf(p.course.date+'T12:00:00')===mondayOf(currentDate.value)) : selectedCourses.value.flatMap(course =>
  coursePeriods(course).map(period => ({ ...period, course }))))
const allPeriods = computed(() => {
  const course = recommendedCourse.value
  const candidate = course ? coursePeriods(course).map(p => ({ ...p, course, recommended: true })) : []
  return [...selectedPeriods.value, ...candidate]
})
const todayPeriods = computed(() => [...new Set(selectedPeriods.value.filter(p => p.day === todayNumber.value).map(p => p.end))].sort((a, b) => a - b))
const daySessions = computed(() => allPeriods.value.filter(p => p.day === selectedDay.value).sort((a, b) => a.start - b.start))
const nextSession = computed(() => {
  if (actual.value) {
    const today=currentDate.value.toLocaleDateString('sv-SE')
    const p=actual.value.find(x=>x.course.date>today || (x.course.date===today && x.end>periodDone.value))
    return p && {...p,daysAhead:p.course.date!==today,dayLabel:p.course.date+' '+dayNames[p.day-1]}
  }
  const ordered = selectedPeriods.value.map(p => {
    let daysAhead = (p.day - todayNumber.value + 7) % 7
    if (daysAhead === 0 && p.end <= periodDone.value) daysAhead = 7
    return { ...p, daysAhead, dayLabel: daysAhead === 7 ? '下' + dayNames[p.day - 1] : dayNames[p.day - 1] }
  }).sort((a, b) => a.daysAhead - b.daysAhead || a.start - b.start)
  return ordered[0]
})
const nextSessionLabel = computed(() => {
  if (!nextSession.value) return '我的课序'
  if (nextSession.value.daysAhead) return '下个上课日'
  return periodDone.value ? '下一节课' : '今日第一门课'
})
const slots = computed(() => scheduleSlots(allPeriods.value, 8))
const timetable = computed(() => slots.value.map(slot => weekDays.value.map((_, day) =>
  allPeriods.value.filter(p => p.day === day + 1 && p.start <= slot.end && slot.start <= p.end))))
function courseLink(course) {
  return { path: '/courses', query: { focus: course.name, courseId: course.courseId || course.id } }
}
function requestLink(item) {
  return { path: role === ROLE.STUDENT ? '/ai' : '/approvals', query: { requestId: item.id } }
}

const heroText = computed(() => {
  if (isCounselor.value) return pending.value.length
    ? `有 ${pending.value.length} 个申请等待审批。` : '目前没有待审批申请，可查看学业预警。'
  if (role === ROLE.TEACHER) {
    return pending.value.length
      ? `有 ${pending.value.length} 个申请等待你审批，也可以直接进入成绩录入。`
      : '目前没有待审批申请，可以查看公告或进入成绩录入。'
  }
  return '查看选课情况、维护基础数据，或处理教务审批。'
})

const heroActions = computed(() => {
  if (isCounselor.value) return [
    { label: '待我审批', path: '/approvals', primary: true },
    { label: '学业预警', path: '/warning' }
  ]
  if (role === ROLE.TEACHER) {
    return [
      { label: '审批中心', path: '/approvals', icon: 'Checked', primary: true },
      { label: '成绩录入', path: '/teacher/score-entry', icon: 'EditPen' }
    ]
  }
  return [
    { label: '数据看板', path: '/admin/dashboard', icon: 'DataAnalysis', primary: true },
    { label: '基础数据', path: '/admin/basic', icon: 'Grid' }
  ]
})

const TEACHER_ENTRIES = [
  { path: '/approvals', title: '审批中心', desc: '退课 / 补选 / 请假审批', icon: 'Checked' },
  { path: '/teacher/score-entry', title: '成绩录入', desc: '按课程录入学生成绩', icon: 'EditPen' },
  { path: '/notices', title: '公告通知', desc: '查看教务公告', icon: 'Bell' }
]
const ADMIN_ENTRIES = [
  { path: '/admin/dashboard', title: '数据看板', desc: '平台运行概况', icon: 'DataAnalysis' },
  { path: '/approvals', title: '教务处审批', desc: '退课 / 补选 / 请假备案', icon: 'Checked' },
  { path: '/admin/basic', title: '基础数据管理', desc: '院系 / 班级 / 课程等', icon: 'Grid' },
  { path: '/admin/ai-logs', title: 'AI 统计与日志', desc: '本地 vs 云端对比', icon: 'MagicStick' },
  { path: '/admin/logs', title: '操作日志', desc: '操作审计追踪', icon: 'Document' }
]
const quickEntries = computed(() => {
  if (role === ROLE.ADMIN) return ADMIN_ENTRIES
  if (isCounselor.value) return [
    TEACHER_ENTRIES[0],
    { path: '/warning', title: '学业预警', desc: '查看学生预警明细', icon: 'Bell' },
    TEACHER_ENTRIES[2]
  ]
  return TEACHER_ENTRIES
})

const roleStats = computed(() => {
  if (role === ROLE.TEACHER) {
    return [
      { label: '待我审批', value: pending.value.length, foot: pending.value.length ? '需要处理' : '暂无待办', icon: 'Timer' },
      { label: '我的课程', value: myCourses.value.length, foot: '本学期授课', icon: 'Notebook' },
      { label: '已处理', value: history.value.length, foot: '历史审批', icon: 'Checked' },
      { label: '最新公告', value: noticesFailed.value ? '—' : notices.value.length, foot: noticesFailed.value ? '暂不可用' : '可查看', icon: 'Bell' }
    ]
  }
  const s = summary.value || {}
  const aiCalls = (s.aiTrend || []).reduce((sum, r) => sum + Number(r.cnt || 0), 0)
  return [
    { label: '登录账号', value: s.userCount ?? '—', foot: '账号总数', icon: 'User' },
    { label: '课程总数', value: s.courseCount ?? '—', foot: '当前与历史学期', icon: 'Notebook' },
    { label: '选课记录', value: s.selectionCount ?? '—', foot: '平台累计', icon: 'Checked' },
    { label: 'AI 问答', value: s.aiTrend ? aiCalls : '—', foot: '近 14 天调用', icon: 'MagicStick' }
  ]
})

const aiItems = computed(() => {
  if (suggestions.value.length) return suggestions.value.slice(0, 3)
  return [
    { type: 'course', title: '推荐周三下午的课', desc: '结合课表与剩余学分', prompt: '推荐周三下午的课' },
    { type: 'approval', title: '我的申请到哪了', desc: '查看审批进度与意见', prompt: '我的申请到哪了' },
    { type: 'notice', title: '最近有什么公告', desc: '补退选与教学安排', prompt: '最近有什么公告' }
  ]
})
const aiSummary = computed(() => {
  if (pending.value.length) {
    return `你有 ${pending.value.length} 个申请在审批中，本学期还可以选 ${Math.max(0, 30 - totalCredit.value)} 学分。`
  }
  return `目前没有待审批申请，本学期还可以选 ${Math.max(0, 30 - totalCredit.value)} 学分。`
})

function aiIcon(type) {
  return { approval: 'Timer', course: 'Notebook', score: 'DataLine', notice: 'Bell' }[type] || 'MagicStick'
}
function handleAiItem(item) {
  if (item.type === 'approval') return router.push({ path: '/ai', query: { requests: '1' } })
  if (item.type === 'score') return router.push('/scores')
  if (item.type === 'notice') return router.push('/notices')
  return openAi(item.prompt)
}
const question = ref('')
function openAi(prompt) {
  router.push({ path: '/ai', query: prompt ? { q: prompt } : {} })
}
function targetText(type) {
  return type === 'STUDENT' ? '学生' : type === 'TEACHER' ? '教师' : '全体'
}
function openNotice(n) {
  currentNotice.value = n
  detailVisible.value = true
}

async function loadNotices() {
  noticesFailed.value = false
  try {
    const page = await noticeApi.page({ pageNum: 1, pageSize: 6 })
    notices.value = page?.records || []
  } catch {
    noticesFailed.value = true
  }
}
async function loadRecommendations() {
  recommendationFailed.value = false
  try { recommendations.value = await aiApi.recommendations() || [] }
  catch {
    recommendations.value = []
    recommendationFailed.value = true
  }
}
async function loadStudentData() {
  student.value = await loadSelf()
  if (!student.value) return
  const [sel, cs, g, pend, sug, calendar] = await Promise.all([
    selectionApi.list(student.value.id), courseApi.list(), selectionApi.gpa(student.value.id),
    approvalApi.mine('PENDING'), aiApi.suggestions().catch(() => []), request.get('/calendar/mine'), loadRecommendations()
  ])
  actual.value=calendar.terms.length ? calendar.lessons.map(actualPeriod).sort((a,b)=>a.course.date.localeCompare(b.course.date)||a.start-b.start) : null
  selections.value = sel || []
  courses.value = cs || []
  gpa.value = g
  pending.value = pend || []
  suggestions.value = sug || []
}
async function loadTeacherPending() {
  const [pend, mine, hist] = await Promise.all([approvalApi.pending(), courseApi.mine(), approvalApi.history()])
  pending.value = pend || []
  myCourses.value = mine || []
  history.value = hist || []
}
async function loadHome() {
  loading.value = true
  loadFailed.value = false
  try {
    await loadNotices()
    if (role === ROLE.STUDENT) await loadStudentData()
    else if (role === ROLE.TEACHER) await loadTeacherPending()
    else summary.value = await dashboardApi.summary()
  } catch {
    loadFailed.value = true
  } finally {
    loading.value = false
  }
}
onMounted(() => {
  loadHome()
  dateTimer = window.setInterval(() => { currentDate.value = new Date() }, 60000)
})
onBeforeUnmount(() => clearInterval(dateTimer))
</script>

<style scoped>
.home-page { min-height: 150px; display: flex; flex-direction: column; gap: 16px; }
.home-alert { margin: 0; }

/* 登录与工作台共用本地校园图片。纸色底衬托标题，右侧显示校园建筑。 */
.campus-banner {
  position: relative; isolation: isolate; overflow: hidden; border-radius: var(--sc-radius);
  background: var(--sc-surface-2); border: 1px solid var(--sc-border); color: var(--sc-text); padding: 24px 32px;
}
.campus-banner::before {
  content: ''; position: absolute; z-index: -1; inset: 0 0 0 24%;
  background: linear-gradient(90deg, var(--sc-surface-2) 2%, rgb(250 246 237 / 95%) 21%, transparent 70%),
              url('../assets/campus-library.svg') center 57% / cover;
}
.banner-copy { max-width: 62%; }
.banner-date { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; color: var(--sc-regular); font-size: 12px; font-weight: 500; }
.banner-copy h1 { margin: 8px 0 14px; color: var(--sc-text); font-size: clamp(30px, 3vw, 46px); line-height: 1.22; letter-spacing: .04em; }
.banner-copy p { margin: -4px 0 14px; font-size: 14px; line-height: 1.6; }
.hero-actions { display: flex; flex-wrap: wrap; gap: 12px; }
.banner-action { display: inline-flex; align-items: center; gap: 12px; background: var(--sc-primary); color: var(--sc-surface); border-radius: 6px; padding: 9px 14px; font-size: 13px; font-weight: 650; }
.banner-action.secondary { background: var(--sc-surface); color: var(--sc-primary); box-shadow: inset 0 0 0 1px var(--sc-border-strong); }
.banner-action:hover { background: var(--sc-primary-2); color: var(--sc-surface); }
.banner-action:focus-visible { outline-color: var(--sc-primary); }
/* ============ stats ledger ============ */
.home-stats {
  display: grid; grid-template-columns: repeat(4, 1fr);
  background: var(--sc-surface); border: 1px solid var(--sc-border);
  border-radius: var(--sc-radius); overflow: hidden;
}
.home-stat { padding: 16px 20px; border-right: 1px solid var(--sc-border); }
.home-stat:last-child { border-right: 0; }
.stat-top { display: flex; align-items: center; gap: 7px; color: var(--sc-muted); font-size: 11px; }
.stat-top .el-icon { color: var(--sc-faint); width: 15px; height: 15px; }
.stat-value {
  margin: 8px 0 2px; font-family: var(--sc-font-sans);
  font-size: 34px; font-weight: 600; letter-spacing: -.02em;
  font-variant-numeric: tabular-nums; color: var(--sc-text);
}
.stat-value small { font-family: var(--sc-font-sans); font-size: 12px; font-weight: 400; color: var(--sc-muted); letter-spacing: 0; }
.stat-foot { color: var(--sc-muted); font-size: 12px; }
.stat-bar { height: 4px; background: var(--sc-surface-3); margin-top: 10px; overflow: hidden; }
.stat-bar i { display: block; height: 100%; background: var(--sc-primary); }

/* ============ main grid ============ */
.home-grid { display: grid; grid-template-columns: minmax(0, 1.62fr) minmax(320px, .9fr); gap: 16px; align-items: start; }
.side-col { display: flex; flex-direction: column; gap: 16px; }
.paper-panel {
  min-width: 0; background: var(--sc-surface); border: 1px solid var(--sc-border);
  border-radius: var(--sc-radius); overflow: hidden;
}
.panel-head {
  display: flex; align-items: center; justify-content: space-between;
  gap: 12px; padding: 15px 18px 11px;
}
.panel-title {
  display: flex; align-items: center; gap: 7px;
  font-family: var(--sc-font-serif); font-size: 17px; font-weight: 600; color: var(--sc-text);
}
.panel-title .el-icon { color: var(--sc-primary); width: 15px; height: 15px; }
.panel-sub { color: var(--sc-faint); font-size: 12px; }
.panel-head :deep(.el-button) { font-size: 12px; }

/* ============ timetable ============ */
.tt-wrap { padding: 0 14px 12px; }
.tt-grid { display: grid; grid-template-columns: 48px repeat(var(--day-count), minmax(0, 1fr)); gap: 5px; }
.tt-mobile-hint { display: none; }
.tt-corner { border-bottom: 1px solid var(--sc-border); }
.tt-head {
  text-align: center; padding: 2px 0 8px; color: var(--sc-faint); font-size: 12px;
  border-bottom: 1px solid var(--sc-border);
}
.tt-head b { display: block; color: var(--sc-text); font-size: 11px; font-weight: 600; margin-bottom: 1px; }
.tt-head.today { background: var(--sc-primary-soft); border-radius: 6px 6px 0 0; }
.tt-head.today b { color: var(--sc-primary); }
.tt-head.today::after {
  content: ""; display: block; width: 14px; height: 1px;
  background: var(--sc-primary); margin: 3px auto 0;
}
.tt-time {
  display: flex; align-items: flex-start; justify-content: center;
  padding-top: 10px; border-top: 1px solid var(--sc-border);
  color: var(--sc-faint); font-size: 12px;
}
.tt-cell { min-height: 72px; border-top: 1px solid var(--sc-border); padding: 3px; }
.course-block {
  height: 100%; min-height: 64px; padding: 7px 8px;
  display: flex; flex-direction: column; gap: 2px;
  border-left: 2px solid var(--sc-primary); background: var(--sc-surface-2);
}
.course-block b { font-family: var(--sc-font-serif); font-size: 13px; font-weight: 600; line-height: 1.3; color: var(--sc-text); }
.course-block span { color: var(--sc-muted); font-size: 12px; }
.course-block small { margin-top: auto; color: var(--sc-faint); font-size: 12px; }
.course-block em {
  width: fit-content; margin-top: 2px; padding: 1px 5px;
  background: var(--sc-accent-soft); color: var(--sc-accent);
  font-style: normal; font-size: 12px;
}
.course-block.pending { background: var(--sc-accent-soft); border-color: var(--sc-accent); }
.course-block.recommend {
  align-items: center; justify-content: center; text-align: center;
  border: 1px dashed var(--sc-primary-3); background: transparent; color: var(--sc-primary);
}
.course-block.recommend .el-icon { color: var(--sc-primary-3); width: 13px; height: 13px; }
.course-block.recommend b { color: var(--sc-primary); font-size: 12px; }
.course-block.recommend span { color: var(--sc-primary); font-size: 11px; }
.tt-legend { display: flex; align-items: center; gap: 14px; padding: 10px 4px 0; color: var(--sc-faint); font-size: 12px; }
.tt-legend i { display: inline-block; width: 7px; height: 7px; margin-right: 4px; vertical-align: 0; }
.tt-legend .ink { background: var(--sc-primary); }
.tt-legend .brown { background: var(--sc-accent); }
.tt-legend .dash { width: 11px; height: 7px; border: 1px dashed var(--sc-primary-3); background: transparent; }

/* ============ AI ============ */
.ai-panel { padding-bottom: 14px; }
.ai-head { padding-bottom: 4px; }
.ai-text { margin: 4px 18px 8px; color: var(--sc-muted); font-size: 13px; line-height: 1.7; }
.ai-list { padding: 0 18px; display: flex; flex-direction: column; }
.ai-item {
  display: flex; align-items: center; gap: 9px; width: 100%;
  padding: 9px 0; border: 0; border-top: 1px solid var(--sc-border);
  background: transparent; text-align: left; color: inherit;
}
.ai-item:hover .ai-item-main b { color: var(--sc-primary); }
.ai-item-icon {
  width: 25px; height: 25px; flex: none; display: grid; place-items: center;
  border: 1px solid var(--sc-border); background: var(--sc-surface-2); color: var(--sc-primary);
}
.ai-item-icon .el-icon { width: 13px; height: 13px; }
.ai-item-main { flex: 1; min-width: 0; }
.ai-item-main b { display: block; color: var(--sc-text); font-size: 12px; font-weight: 600; }
.ai-item-main span { display: block; margin-top: 1px; color: var(--sc-muted); font-size: 12px; }
.ai-chev { color: var(--sc-faint); width: 12px; height: 12px; }
.ai-ask {
  display: flex; align-items: center; gap: 7px; width: calc(100% - 36px);
  margin: 12px 18px 0; padding: 8px 9px;
  border: 1px solid var(--sc-border); background: var(--sc-surface-2);
  color: var(--sc-faint); font-size: 12px; text-align: left;
}

/* ============ notices ============ */
.notice-list { padding: 0 18px 8px; }
.notice-row {
  display: flex; align-items: flex-start; gap: 8px; width: 100%;
  padding: 9px 0; border: 0; border-top: 1px solid var(--sc-border);
  background: transparent; text-align: left; color: inherit;
}
.notice-row:hover .notice-main b { color: var(--sc-primary); }
.notice-dot { width: 6px; height: 6px; margin-top: 5px; flex: none; border-radius: 50%; background: var(--sc-primary); }
.notice-dot.student { background: var(--sc-accent); }
.notice-main { flex: 1; min-width: 0; }
.notice-main b {
  display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  color: var(--sc-text); font-size: 12px; font-weight: 600;
}
.notice-main span { display: block; margin-top: 2px; color: var(--sc-faint); font-size: 12px; }

/* ============ course table ============ */
.course-panel { margin-top: 0; }
.home-course-table { width: 100%; border-collapse: collapse; }
.home-course-table th {
  padding: 0 18px 9px; text-align: left;
  color: var(--sc-faint); font-size: 12px; font-weight: 600; letter-spacing: .04em;
}
.home-course-table td {
  padding: 11px 18px; border-top: 1px solid var(--sc-border);
  color: var(--sc-regular); font-size: 13px; vertical-align: middle;
}
.course-name { display: flex; align-items: center; gap: 8px; }
.course-dot { width: 7px; height: 7px; flex: none; }
.course-name b { display: block; color: var(--sc-text); font-size: 13px; font-weight: 600; }
.course-name small { display: block; margin-top: 1px; color: var(--sc-faint); font-size: 12px; }
.home-course-table .num { font-family: var(--sc-font-serif); font-size: 14px; color: var(--sc-text); }
.home-course-table .score { font-family: var(--sc-font-serif); font-size: 15px; font-weight: 600; color: var(--sc-text); }
.status-tag { display: inline-block; padding: 2px 6px; border: 1px solid var(--sc-border); font-size: 12px; }
.status-tag.green { color: var(--sc-success); background: var(--sc-success-soft); border-color: #cdd9cd; }
.status-tag.amber { color: var(--sc-accent); background: var(--sc-accent-soft); border-color: #e0c8b6; }
.status-tag.gray { color: var(--sc-muted); background: var(--sc-surface-2); }
.table-link { border: 0; background: transparent; padding: 0; color: var(--sc-primary); font-size: 12px; }
.table-link:hover { text-decoration: underline; }
.empty-row { text-align: center; color: var(--sc-faint) !important; padding: 28px 18px !important; }
.home-mobile-courses { display: none; }
.hmc-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 12px 18px; border-top: 1px solid var(--sc-border); }
.hmc-main b { display: block; color: var(--sc-text); font-family: var(--sc-font-serif); font-size: 12.5px; font-weight: 600; }
.hmc-main span { display: block; margin-top: 3px; color: var(--sc-faint); font-size: 12px; }
.hmc-side { display: flex; align-items: center; gap: 8px; flex-shrink: 0; }
.hmc-score { font-family: var(--sc-font-serif); font-size: 16px; color: var(--sc-text); }

/* ============ teacher/admin ============ */
.quick-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.quick-card {
  border-radius: var(--sc-radius);
  display: flex; align-items: center; gap: 11px;
  padding: 16px 17px; border: 1px solid var(--sc-border);
  background: var(--sc-surface); text-align: left; color: inherit;
  transition: border-color .15s, background .15s;
}
.quick-card:hover { border-color: var(--sc-primary-3); background: var(--sc-surface-2); }
.quick-icon {
  border-radius: var(--sc-radius-sm);
  width: 32px; height: 32px; flex: none; display: grid; place-items: center;
  border: 1px solid var(--sc-border); color: var(--sc-primary); background: var(--sc-surface-2);
}
.quick-icon .el-icon { width: 16px; height: 16px; }
.quick-main { flex: 1; min-width: 0; }
.quick-main b { display: block; color: var(--sc-text); font-family: var(--sc-font-serif); font-size: 14px; font-weight: 600; }
.quick-main span { display: block; margin-top: 3px; color: var(--sc-muted); font-size: 12px; }
.quick-arrow { color: var(--sc-faint); width: 14px; height: 14px; }
.pending-panel { margin-top: 0; }
.pending-list { padding: 0 18px 10px; }
.pending-row {
  display: flex; align-items: center; gap: 10px; width: 100%;
  padding: 10px 0; border: 0; border-top: 1px solid var(--sc-border);
  background: transparent; text-align: left; color: inherit;
}
.pending-type {
  padding: 2px 6px; border: 1px solid var(--sc-border);
  color: var(--sc-primary); background: var(--sc-primary-soft); font-size: 12px;
}
.pending-title { flex: 1; min-width: 0; color: var(--sc-text); font-size: 11px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pending-student { color: var(--sc-muted); font-size: 12px; }
.pending-row .el-icon { color: var(--sc-faint); width: 13px; height: 13px; }
.wide-notice { margin-top: 0; }

/* ============ dialog ============ */
.notice-meta { display: flex; align-items: center; gap: 10px; color: var(--sc-faint); font-size: 11px; margin-bottom: 12px; }
.notice-content { color: var(--sc-regular); font-size: 13px; line-height: 1.9; white-space: pre-wrap; }

@media (max-width: 1180px) {
  .home-grid { grid-template-columns: 1fr; }
  .side-col { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
  .home-stats { grid-template-columns: repeat(2, 1fr); }
  .home-stat:nth-child(2) { border-right: 0; }
  .home-stat:nth-child(1), .home-stat:nth-child(2) { border-bottom: 1px solid var(--sc-border); }
  .quick-grid { grid-template-columns: repeat(2, 1fr); }
}
@media (max-width: 760px) {
  .home-stats { grid-template-columns: 1fr 1fr; }
  .side-col { grid-template-columns: 1fr; }
  .quick-grid { grid-template-columns: 1fr; }
  .home-course-table { display: none; }
  .home-mobile-courses { display: block; }
  .tt-wrap { overflow-x: auto; -webkit-overflow-scrolling: touch; }
  .tt-grid { min-width: 620px; }
  .tt-mobile-hint { display: block; padding: 8px 4px 0; color: var(--sc-faint); font-size: 12px; }
}
/* 日程与待办 */
.agenda-meta, .agenda-request, .load-error { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.agenda h2 { font: 600 24px/1.45 var(--sc-font-serif); margin: 10px 0 4px; overflow-wrap: anywhere; }
.agenda-link, .section-info a { color: var(--sc-primary); font-size: 13px; }
.agenda-course { padding: 16px 20px; border-radius: var(--sc-radius); border: 1px solid var(--sc-border); background: var(--sc-surface); }


.agenda-meta { color: var(--sc-muted); font-size: 12px; }
.agenda-link { display: inline-flex; gap: 6px; align-items: center; min-height: 28px; font-weight: 600; }
.agenda-link:hover { text-decoration: underline; }
.queue-empty { display: flex; align-items: center; gap: 8px; padding: 0 18px 16px; margin: 4px 0 0; color: var(--sc-muted); }
.agenda-meta strong { display: inline-flex; gap: 8px; align-items: center; color: var(--sc-primary); font-size: 14px; }
.agenda-meta label { display: inline-flex; align-items: center; gap: 6px; }
.agenda-meta select { font: inherit; color: var(--sc-text); background: var(--sc-surface); border: 1px solid var(--sc-border); border-radius: 3px; padding: 5px; }
.agenda-course p, .section-info { font-size: 13px; line-height: 1.6; color: var(--sc-muted); margin: 7px 0; }
.agenda-request { padding: 8px 0; color: var(--sc-text); font-size: 13px; }
.agenda-request small { display: block; color: var(--sc-muted); margin-top: 3px; }
.load-error { padding: 20px; }
.tt-head span, .tt-time, .tt-legend, .course-block span { font-size: 11px; }
.course-block { min-height: auto; height: auto; }
.student-stats { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.student-stats .home-stat { border-bottom: 0; }
.student-stats .home-stat:nth-child(2) { border-right: 1px solid var(--sc-border); }
.day-agenda { display: none; }
@media(max-width:760px) {
  .day-agenda { display: block; padding: 0 12px 6px; }
  .tt-wrap:not(.show-week) { display: none; }
  .day-picker { display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); gap: 2px; }
  .day-picker button { padding: 8px 0; border: 0; background: var(--sc-surface-2); color: var(--sc-muted); font-size: 12px; }
  .day-picker button[aria-pressed=true] { background: var(--sc-primary); color: white; }
  .day-session { display: flex; gap: 12px; align-items: baseline; padding: 9px 0; border-bottom: 1px solid var(--sc-border); font-size: 13px; }
  .day-session span { color: var(--sc-muted); flex: none; }
  .day-session a { color: var(--sc-primary); text-decoration: underline; }
  .week-switch { min-height: 36px; }
  .student-stats .home-stat { padding: 10px 7px; }
  .student-stats .stat-value { margin-top: 5px; font-size: 24px; }
  .student-stats .stat-value small { font-size: 12px; }
  .student-stats .stat-top { gap: 4px; font-size: 11px; }
  .agenda h2 { font-size: 21px; }
  .campus-banner { padding: 18px; }
  .campus-banner::before { left: 10%; background-position: center, 60% center; }
  .banner-copy { max-width: 100%; }
  .campus-banner::before { background-image: linear-gradient(90deg, var(--sc-surface-2) 12%, rgb(250 246 237 / 97%) 50%, rgb(250 246 237 / 15%)), url('../assets/campus-library.svg'); }
  .banner-copy p { max-width: 70%; }
  .banner-date { font-size: 11px; gap: 4px; }
  .agenda-course { padding: 12px 16px; }
  .tt-grid { min-width: calc(48px + var(--day-count) * 100px); }
}

.campus-banner.compact { padding: 15px 24px; }
.compact .banner-copy h1 { margin: 4px 0 10px; font-size: clamp(30px, 2.6vw, 40px); }
.student-stats .home-stat { padding: 8px 16px; }
.side-col.agenda { gap: 12px; }
.agenda-course { padding: 12px 18px; }
.agenda-course h2 { margin: 5px 0 2px; }
.agenda-course p { margin: 3px 0; }
.agenda .ai-head { padding-top: 12px; }
.side-col .ai-ask { margin-top: 8px; }
@media (max-width:760px) {
  .campus-banner.compact { padding: 15px; }
}
.student-stats .stat-value { margin: 3px 0; font-size: 26px; color: var(--sc-primary); }
.student-stats .stat-top, .course-block span { font-size: 12px; }
.student-stats a:hover { background: var(--sc-primary-soft); }
.course-block:not(.pending,.recommend) { background: #eff3f7; border-color: #9baec2; border-radius: 5px; overflow-wrap: anywhere; }
.course-block.today:not(.pending) { background: #e0eaf4; border-color: var(--sc-primary); }
.course-dot { background: var(--sc-primary); }
.agenda-meta { flex-wrap: wrap; }
.requests { padding: 12px 18px; }
.requests summary, .ai-list summary { cursor: pointer; font-size: 13px; color: var(--sc-primary); }
.ai-panel { background: linear-gradient(110deg, var(--sc-surface), #edf3fa); }
.ai-ask { background: white; border-radius: 8px; padding: 5px 6px 5px 12px; }
.ai-ask input { flex: 1; min-width: 0; border: none; font-size: 14px; }
.ai-ask button { display: grid; place-items: center; background: var(--sc-primary); border: none; color: white; border-radius: 6px; width: 34px; height: 34px; }
.campus-news .notice-main { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.campus-news .notice-main b { font-size: 14px; }
.campus-news .notice-main span { flex: none; }
@media (max-width:760px) {
  .student-stats { grid-template-columns: repeat(2,minmax(0,1fr)); }
  .student-stats .home-stat:nth-child(even) { border-right: none; }
  .campus-news .notice-main { display: block; }
}

@media (prefers-reduced-motion: no-preference) {
  .banner-copy, .student-stats, .schedule-panel, .side-col > *, .campus-news {
    animation: arrive .65s cubic-bezier(.2,.75,.3,1) backwards;
  }
  .student-stats { animation-delay: .1s; }
  .schedule-panel { animation-delay: .18s; }
  .side-col > * { animation-delay: .26s; }
  .side-col .event-list { animation-delay: .34s; }
  .side-col .ai-panel, .campus-news { animation-delay: .42s; }
  .stat-bar i { transform-origin: left; animation: fill-credit 1s .25s ease-out backwards; }
  .course-block, .notice-row, .banner-action { transition: transform .2s, box-shadow .2s; }
  .course-block:hover, .banner-action:hover { transform: translateY(-3px); box-shadow: 0 5px 12px #263f601c; }
  .notice-row:hover { transform: translateX(4px); }
  .side-col :deep(.compact details[open] > :not(summary)), .day-session { animation: reveal .3s ease-out; }
}
.campus-banner .banner { left: 35%; width: 65%; z-index: -1; }
@keyframes arrive { from { opacity: 0; transform: translateY(28px); } }
@keyframes reveal { from { opacity: 0; transform: translateY(-6px); } }
@keyframes fill-credit { from { transform: scaleX(0); } }
</style>
