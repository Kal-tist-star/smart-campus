<template>
  <div class="sc-view">
    <header class="sc-page-head"><h1 class="sc-page-title">课程与选课</h1></header>
    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <span>课程目录</span>
          <div class="head-right">
            <el-button type="primary" :loading="recLoading" @click="openRecommend">
              <span class="ai-star">✨</span>AI 推荐课程
            </el-button>
            <el-select v-model="semester" placeholder="当前学期" @change="changeSemester" style="width: 210px">
              <el-option v-for="option in SEMESTER_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
            </el-select>
            <el-input v-model="keyword" placeholder="搜索课程名" clearable style="width: 200px"
                      @keyup.enter="search" @clear="search">
              <template #append><el-button @click="search">搜索</el-button></template>
            </el-input>
          </div>
        </div>
      </template>

      <el-alert v-if="!loading && !loadError && !student" type="warning" :closable="false" show-icon
        title="当前账号未关联学生档案,选课功能仅对学生开放" style="margin-bottom:12px" />
      <el-alert v-if="focusText" type="info" show-icon :closable="true" @close="clearFocus"
        :title="`已定位到课程「${focusText}」：选课/退课都会进入审批或选课校验流程`"
        style="margin-bottom:12px" />

      <div v-if="student" class="stats-bar">
        <span class="stat-item">所选学期已选 <b>{{ semesterSelections.length }}</b> 门</span>
        <span class="stat-item">已选学分 <b>{{ selectedCredit }}</b> / {{ MAX_CREDIT }}</span>
        <el-progress :percentage="Math.min(100, Math.round(selectedCredit / MAX_CREDIT * 100))"
                     :stroke-width="12" :color="creditColor" style="flex:1;max-width:420px" />
        <span class="stat-hint">每学期选课学分上限 {{ MAX_CREDIT }} 学分</span>
      </div>

      <el-alert v-if="loadError" type="error" :closable="false" title="课程资料读取失败">
        <el-button link @click="load(page)">重新加载</el-button>
      </el-alert>
      <div v-if="!loadError" class="course-table-wrap">
      <el-table :data="courses" v-loading="loading" :row-class-name="rowClass">
        <el-table-column prop="name" label="课程名称" min-width="150" />
        <el-table-column prop="credit" label="学分" width="70" />
        <el-table-column prop="hours" label="课时" width="70" />
        <el-table-column prop="semester" label="学期" width="120" />
        <el-table-column prop="scheduleTime" label="上课时间" width="120" />
        <el-table-column label="选课情况" width="110">
          <template #default="{ row }">
            <span :class="full(row) ? 'full' : 'free'">
              {{ row.selectedCount || 0 }}/{{ row.capacity ?? '待核实' }}{{ full(row) ? '(已满)' : '' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="状态" min-width="150">
          <template #default="{ row }">
            <el-tag :type="rowState(row).tone" size="small">{{ rowState(row).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button v-if="rowState(row).button" plain size="small" :loading="acting === row.id"
                       :disabled="!student || loading" @click="act(row)">{{ rowState(row).button }}</el-button>
            <el-button v-if="student && isCurrent(row)" link type="primary" :disabled="loading"
                       @click="openPlan(row)">试算</el-button>
          </template>
        </el-table-column>
      </el-table>
      </div>

      <div v-if="!loadError" class="mobile-course-list" v-loading="loading">
        <div v-for="row in courses" :key="row.id" class="mobile-course-card">
          <div class="mc-head">
            <b>{{ row.name }}</b>
            <span>{{ row.credit }} 学分</span>
          </div>
          <div class="mc-meta">
            {{ row.semester }} · {{ row.scheduleTime || '未排课' }} ·
            {{ row.selectedCount || 0 }}/{{ row.capacity ?? '待核实' }}{{ full(row) ? '（已满）' : '' }}
          </div>
          <div class="mc-foot">
            <el-button v-if="student && isCurrent(row)" link type="primary" :disabled="loading"
                       @click="openPlan(row)">试算</el-button>
            <el-tag :type="rowState(row).tone" size="small">{{ rowState(row).label }}</el-tag>
            <el-button v-if="rowState(row).button" plain size="small" :loading="acting === row.id"
                       :disabled="!student || loading" @click="act(row)">{{ rowState(row).button }}</el-button>
          </div>
        </div>
      </div>

      <el-pagination v-if="!loadError" style="margin-top:12px;justify-content:flex-end" background layout="total, prev, pager, next"
        :total="total" :page-size="size" :current-page="page" @current-change="changePage" />

      <CoursePlanDialog v-model="planOpen" :course="planCourse" @locate="locatePlanCourse" />
      <ApprovalFormDialog v-model="dropDialog" type="COURSE_DROP" :course="formCourse"
                          @success="onFormSuccess" />
      <ApprovalFormDialog v-model="addDialog" type="COURSE_ADD" :course="formCourse"
                          @success="onFormSuccess" />

      <!-- AI 推荐课程（任务#13） -->
      <el-dialog v-model="recOpen" title="AI 推荐课程" width="640px" @closed="recSlow = false">
        <div class="rec-filter">
          <el-select v-model="recDay" placeholder="周几" style="width: 130px">
            <el-option v-for="d in DAY_OPTIONS" :key="d" :label="d" :value="d" />
          </el-select>
          <el-select v-model="recTime" placeholder="时间段" style="width: 150px">
            <el-option v-for="t in TIME_OPTIONS" :key="t" :label="t" :value="t" />
          </el-select>
          <el-button type="primary" :loading="recLoading" @click="loadRecommend">获取推荐</el-button>
        </div>

        <div class="rec-body" v-loading="recLoading" element-loading-text="AI 正在分析你的选课情况…">
          <el-alert v-if="recError" type="warning" :closable="false" show-icon :title="recError">
            <el-button link @click="loadRecommend">重试</el-button>
          </el-alert>
          <p v-else-if="recLoading && recSlow" class="rec-slow">接口计算较慢，请再等一会儿…</p>
          <el-empty v-else-if="recLoaded && !recommendations.length" description="当前没有合适的推荐" />
          <div v-else-if="recommendations.length" class="rec-list">
            <div v-for="item in recommendations" :key="item.courseId || item.name" class="rec-card">
              <div class="rec-head">
                <strong>{{ item.name || item.courseName || '未命名课程' }}</strong>
                <el-tag v-if="item.matchesTimePreference === false || (item.matchesTimePreference == null && item.reason?.includes('备选，未完全匹配'))"
                        type="warning" size="small">备选 · 时间未完全匹配</el-tag>
                <span class="rec-credit">{{ item.credit ?? '-' }} 学分</span>
              </div>
              <div class="rec-meta">
                {{ item.teacherName || '任课教师待定' }} · {{ item.scheduleTime || '时间待定' }}
                <template v-if="item.semester"> · {{ item.semester }}</template>
                · 已选 {{ item.selectedCount ?? 0 }}/{{ item.capacity ?? '-' }}
              </div>
              <p class="rec-reason">{{ item.reason || '暂无推荐理由' }}</p>
              <div class="rec-actions">
                <el-button size="small" type="primary" plain @click="pickRecommend(item)">去选课</el-button>
              </div>
            </div>
          </div>
        </div>
        <template #footer>
          <span class="rec-foot">推荐结果由 AI 根据排课与名额生成，仅供参考</span>
        </template>
      </el-dialog>
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, watch, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { approvalApi, aiApi, courseApi, selectionApi } from '../../api'
import { useSelfStudent } from '../../composables/useSelf'
import { getRole, ROLE } from '../../utils/auth'
import { CURRENT_SEMESTER, SEMESTER_OPTIONS } from '../../utils/semester'
import { scheduleConflict } from '../../utils/schedule'
import ApprovalFormDialog from '../../components/ai/ApprovalFormDialog.vue'
import CoursePlanDialog from '../../components/CoursePlanDialog.vue'

const MAX_CREDIT = 30
const courses = ref([])
const total = ref(0)
const page = ref(1)
const size = 10
const keyword = ref('')
const semester = ref(CURRENT_SEMESTER)
const loading = ref(false)
const acting = ref(null)
const selectedIds = ref(new Set())
const selectedScores = ref(new Map())
const takenCourses = ref([])
const semesterSelections = computed(() => takenCourses.value.filter(c => c.semester === semester.value))
const selectedCredit = computed(() => semesterSelections.value.reduce((sum, c) => sum + Number(c.credit || 0), 0))
const loadError = ref(false)
let loadVersion = 0
const router = useRouter()
const pendingCourses = ref(new Map())
const { load: loadSelf } = useSelfStudent()
const student = ref(null)
const route = useRoute()
const dropDialog = ref(false)
const addDialog = ref(false)
const formCourse = ref(null)
const focusText = ref('')
const focusId = ref(null)
const planCourse = ref(null)
const planOpen = ref(false)

function openPlan(course) {
  planCourse.value = course
  planOpen.value = true
}
function locatePlanCourse(course) {
  planOpen.value = false
  router.replace({ path: route.path, query: { focus: course.name, courseId: course.id } })
}

function search() {
  focusId.value = null
  focusText.value = ''
  load(1)
}
/** 清掉 URL 上的 focus/courseId，避免刷新或返回时又锁回单门课程 */
function dropFocusQuery() {
  if (!route.query.focus && !route.query.courseId) return
  const query = { ...route.query }
  delete query.focus
  delete query.courseId
  router.replace({ path: route.path, query })
}
function clearFocus() {
  keyword.value = ''
  focusText.value = ''
  focusId.value = null
  dropFocusQuery()
  load(1)
}
function changeSemester() {
  focusText.value = ''
  focusId.value = null
  dropFocusQuery()
  load(1)
}
function changePage(p) {
  // 翻页即离开定位视图，否则 focusId 会把列表锁死成单门课程
  focusText.value = ''
  focusId.value = null
  dropFocusQuery()
  load(p)
}

const creditColor = computed(() =>
  selectedCredit.value >= MAX_CREDIT ? 'var(--sc-danger)' : selectedCredit.value >= MAX_CREDIT * 0.8 ? 'var(--sc-accent)' : 'var(--sc-primary)')

function full(row) {
  return row.capacity != null && (row.selectedCount || 0) >= row.capacity
}

function isCurrent(row) {
  return row.semester === CURRENT_SEMESTER
}

function hasScore(row) {
  return selectedScores.value.has(row.id)
    && selectedScores.value.get(row.id) !== null
    && selectedScores.value.get(row.id) !== undefined
}

function rowState(row) {
  if (!isCurrent(row)) return { label: selectedIds.value.has(row.id) ? '历史已选' : '历史学期', tone: 'info' }
  if (pendingCourses.value.has(row.id)) return { label: '审批中', tone: 'warning', button: '查看申请' }
  if (hasScore(row)) return { label: '已出成绩', tone: 'info' }
  if (selectedIds.value.has(row.id)) return { label: '已选', tone: 'success', button: '预览退课' }
  const conflict = semesterSelections.value.find(c => scheduleConflict(c.scheduleTime, row.scheduleTime))
  if (conflict) return { label: '与' + conflict.name + '冲突', tone: 'danger' }
  if (selectedCredit.value + Number(row.credit || 0) > MAX_CREDIT) return { label: '超出学分上限', tone: 'danger' }
  if (row.capacity == null) return { label: '容量待核实', tone: 'warning' }
  if (full(row)) return { label: '已满，可申请补选', tone: 'warning', button: '申请补选' }
  return { label: '可直接选', tone: 'success', button: '选课' }
}

function act(row) {
  const request = pendingCourses.value.get(row.id)
  if (request) return router.push({ path: '/ai', query: { requestId: request.id } })
  if (selectedIds.value.has(row.id)) return openDropForm(row)
  if (row.capacity == null) return ElMessage.warning('容量待核实')
  if (full(row)) return openAddForm(row)
  return onSelect(row)
}

async function load(p = 1) {
  const version = ++loadVersion
  page.value = p
  loading.value = true
  loadError.value = false
  try {
    if (!student.value && getRole() === ROLE.STUDENT) student.value = await loadSelf()
    const [data, list, allCourses, pending] = await Promise.all([
      focusId.value ? courseApi.byId(focusId.value).then(c => {
        const records = c?.semester === semester.value ? [c] : []
        return { records, total: records.length }
      }) : courseApi.page({ pageNum: p, pageSize: size, keyword: keyword.value || undefined, semester: semester.value }),
      student.value ? selectionApi.list(student.value.id) : [],
      student.value ? courseApi.list() : [],
      student.value ? approvalApi.mine('PENDING') : []
    ])
    if (version !== loadVersion) return
    courses.value = data.records
    total.value = data.total
    const active = list.filter(s => s.status === 1)
    selectedIds.value = new Set(active.map(s => s.courseId))
    selectedScores.value = new Map(active.map(s => [s.courseId, s.score]))
    takenCourses.value = allCourses.filter(c => selectedIds.value.has(c.id))
    pendingCourses.value = new Map(pending.filter(r => r.payload?.courseId).map(r => [r.payload.courseId, r]))
  } catch {
    if (version === loadVersion) loadError.value = true
  } finally {
    if (version === loadVersion) loading.value = false
  }
}

async function onSelect(row) {
  acting.value = row.id
  try {
    await selectionApi.select(student.value.id, row.id)
    ElMessage.success(`已选「${row.name}」`)
    await load(page.value)
  } catch { /* 业务规则错误由拦截器提示,如冲突/容量/学分上限 */ }
  acting.value = null
}

function openDropForm(row) {
  formCourse.value = row
  dropDialog.value = true
}

function openAddForm(row) {
  formCourse.value = row
  addDialog.value = true
}

async function onFormSuccess() {
  ElMessage.success('申请已提交，等待审批')
  await load(page.value)
}

function rowClass({ row }) {
  return focusText.value && row.name && row.name.includes(focusText.value) ? 'focus-row' : ''
}

// ---- AI 推荐课程（任务#13） ----
const DAY_OPTIONS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const TIME_OPTIONS = ['上午', '下午', '晚上']
const recOpen = ref(false)
const recLoading = ref(false)
const recLoaded = ref(false)
const recError = ref('')
const recSlow = ref(false)
const recDay = ref(currentDayLabel())
const recTime = ref(currentPeriod())
const recommendations = ref([])
let recVersion = 0
let recSlowTimer = null

function currentDayLabel() {
  // getDay(): 0=周日，转换成「周一…周日」
  return DAY_OPTIONS[(new Date().getDay() + 6) % 7]
}
function currentPeriod() {
  const hour = new Date().getHours()
  if (hour < 12) return '上午'
  if (hour < 18) return '下午'
  return '晚上'
}

function openRecommend() {
  recOpen.value = true
  if (!recLoaded.value && !recLoading.value) loadRecommend()
}

async function loadRecommend() {
  if (recLoading.value) return
  const version = ++recVersion
  recLoading.value = true
  recError.value = ''
  recSlow.value = false
  clearTimeout(recSlowTimer)
  recSlowTimer = setTimeout(() => { if (recLoading.value) recSlow.value = true }, 8000)
  try {
    const data = await aiApi.recommendations({
      day: recDay.value || undefined,
      time: recTime.value || undefined
    })
    if (version !== recVersion) return
    recommendations.value = Array.isArray(data) ? data : (data?.records || [])
    recLoaded.value = true
  } catch (e) {
    if (version !== recVersion) return
    recError.value = e?.code === 'ECONNABORTED'
      ? '推荐请求超时，请稍后重试'
      : e?.response?.status === 429
        ? '请求过于频繁，请稍后再试'
        : '推荐加载失败，请稍后重试'
    recLoaded.value = true
  } finally {
    if (version === recVersion) {
      recLoading.value = false
      clearTimeout(recSlowTimer)
    }
  }
}

/** 去选课：复用 focus 机制定位到该课程行；无 courseId 时退化为课程名搜索 */
function pickRecommend(item) {
  const id = item.courseId || item.id
  const name = item.name || item.courseName || ''
  recOpen.value = false
  if (id) {
    router.replace({ path: route.path, query: { focus: name || String(id), courseId: String(id) } })
    ElMessage.success(`已定位到「${name || '推荐课程'}」，请按状态操作`)
  } else if (name) {
    keyword.value = name
    load(1)
    ElMessage.success(`已按课程名「${name}」筛选`)
  }
}

onBeforeUnmount(() => clearTimeout(recSlowTimer))

let focusInited = false
watch(() => [route.query.focus, route.query.courseId], ([name, id]) => {
  const nextText = String(name || '').trim()
  const nextId = id && /^\d+$/.test(id) ? id : null
  // 本地已清空定位时（clearFocus/翻页自己触发的 URL 变更）不再重复拉取
  if (focusInited && !nextText && !nextId && !focusText.value && !focusId.value) return
  focusInited = true
  focusText.value = nextText
  focusId.value = nextId
  if (nextText) keyword.value = nextText
  load(1)
}, { immediate: true })
</script>

<style scoped>
.card-head { display: flex; justify-content: space-between; align-items: center; }
.head-right { display: flex; gap: 10px; }
.full { color: var(--sc-danger); }
.free { color: var(--sc-success); }
.stats-bar { display: flex; align-items: center; gap: 22px; margin-bottom: 14px;
  padding: 10px 16px; background: var(--sc-surface-2); border: 1px solid var(--sc-border);
  border-radius: var(--sc-radius); }
.stat-item { color: var(--sc-muted); font-size: 13px; white-space: nowrap; }
.stat-item b { color: var(--sc-primary); font-family: var(--sc-font-serif); font-size: 17px; margin: 0 2px; }
.stat-hint { color: var(--sc-faint); font-size: 13px; }
.course-table-wrap { width: 100%; }
.mobile-course-list { display: none; }
.mobile-course-card { padding: 12px 0; border-top: 1px solid var(--sc-border); }
.mc-head { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; }
.mc-head b { font-family: var(--sc-font-serif); font-size: 13px; color: var(--sc-text); font-weight: 600; }
.mc-head span { color: var(--sc-muted); font-size: 12px; white-space: nowrap; }
.mc-meta { margin-top: 4px; color: var(--sc-faint); font-size: 12px; line-height: 1.6; }
.mc-foot { margin-top: 8px; display: flex; align-items: center; justify-content: flex-end; gap: 8px; }
:deep(.focus-row td) { background: var(--sc-accent-soft) !important; }
.ai-star { margin-right: 4px; }
.rec-filter { display: flex; gap: 10px; align-items: center; margin-bottom: 14px; flex-wrap: wrap; }
.rec-body { min-height: 220px; }
.rec-slow { margin: 8px 0 0; color: var(--sc-muted); font-size: 13px; }
.rec-list { display: grid; gap: 12px; max-height: 52vh; overflow-y: auto; padding-right: 4px; }
.rec-card { padding: 12px 14px; border: 1px solid var(--sc-border); border-radius: var(--sc-radius); background: var(--sc-surface-2); }
.rec-head { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 10px; }
.rec-head strong { font-family: var(--sc-font-serif); font-size: 15px; color: var(--sc-text); }
.rec-credit { margin-left: auto; color: var(--sc-primary); font-size: 12px; white-space: nowrap; }
.rec-meta { margin-top: 4px; color: var(--sc-faint); font-size: 12px; line-height: 1.6; }
.rec-reason { margin: 8px 0 0; color: var(--sc-muted); font-size: 13px; line-height: 1.7; }
.rec-actions { margin-top: 8px; display: flex; justify-content: flex-end; }
.rec-foot { color: var(--sc-faint); font-size: 12px; }
:deep(.el-dialog) { max-width: 92vw; }
@media (max-width: 760px) {
  .rec-filter :deep(.el-select) { flex: 1; width: auto !important; }
}
@media (max-width: 760px) {
  .card-head { flex-direction: column; align-items: stretch; gap: 10px; }
  .head-right { flex-direction: column; }
  .head-right :deep(.el-select),
  .head-right :deep(.el-input) { width: 100% !important; }
  .stats-bar { flex-wrap: wrap; gap: 8px 14px; }
  .stats-bar :deep(.el-progress) { flex-basis: 100%; max-width: none !important; }
  .stat-hint { flex-basis: 100%; }
  .course-table-wrap { overflow-x: auto; -webkit-overflow-scrolling: touch; margin: 0 -20px; padding: 0 20px; }
  .course-table-wrap :deep(.el-table) { min-width: 820px; }
  .course-table-wrap { display: none; }
  .mobile-course-list { display: flex; flex-direction: column; }
}
</style>
