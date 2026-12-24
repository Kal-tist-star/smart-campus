<template>
  <div class="ai-workspace">
    <ConversationSidebar ref="conversationPanel"
      :conversations="conversations"
      :active-id="activeId"
      :loading="convLoading"
      @new="newChat"
      @select="selectConversation"
      @rename="renameConversation"
      @delete="deleteConversation" />

    <section class="chat-main">
      <header class="chat-head">
        <div class="head-left">
          <div class="assistant-name">教务智能助手</div>
          <el-radio-group v-if="!admin" v-model="mode" size="small" class="mode-switch">
            <el-radio-button value="auto">自动</el-radio-button>
            <el-radio-button value="qa">问答</el-radio-button>
            <el-radio-button value="action">办事</el-radio-button>
          </el-radio-group>
        </div>
        <div class="head-actions">
          <el-button class="mobile-history" size="small" @click="conversationPanel?.openHistory()">历史对话</el-button>
          <el-button v-if="!admin" size="small" plain @click="openRequests()">我的申请</el-button>
          <el-button class="mobile-history" size="small" plain @click="newChat">新对话</el-button>
        </div>
      </header>


      <div ref="listRef" class="msg-list">
        <SuggestionStrip v-if="messages.length === 0" :suggestions="suggestions" @pick="askQuick" />
        <div v-if="messages.length === 0 && !thinking" class="welcome">
          <div class="welcome-icon" aria-hidden="true"><el-icon><ChatDotRound /></el-icon></div>
          <h3>今天想办什么教务事项？</h3>
          <p>查询教务规则和课程，或从这里发起申请。</p>
          <div class="welcome-chips">
            <button v-for="q in quickQuestions" :key="q" class="chip" @click="askQuick(q)"><span>{{ q }}</span><el-icon><TopRight /></el-icon></button>
          </div>
        </div>

        <MessageBubble v-for="(m, i) in messages" :key="i" :message="m"
                       @success="onFormSuccess"
                       @submit-draft="submitDraft"
                       @dismiss-draft="dismissDraft"
                       @cancel-request="cancelRequest"
                       @reapply="reapply"
                       @navigate="onCardNavigate" />

        <div v-if="thinking" class="msg ai">
          <div class="avatar ai">AI</div>
          <div class="bubble typing"><span></span><span></span><span></span></div>
        </div>
      </div>

      <div class="input-bar">
        <el-input v-model="question" type="textarea" :rows="2" resize="none"
                  aria-label="咨询教务问题或描述办事需求" placeholder="输入教务问题，或描述你要办理的事项…"
                  @keydown.enter.prevent="onEnter" />
        <el-button v-if="streaming" type="danger" plain class="send-btn" @click="stopStream">停止生成</el-button>
        <el-button v-else type="primary" class="send-btn" :loading="busy" @click="send">发送</el-button>
      </div>
    </section>

    <el-drawer v-model="requestsVisible" :title="focusedRequest ? '申请回执' : '我的申请'" size="min(480px, 96vw)" @closed="clearRequestLink">
      <el-button v-if="focusedRequest || requestError" link @click="openRequests()">查看全部申请</el-button>
      <p v-if="requestLoading">正在读取申请…</p>
      <el-alert v-else-if="requestError" type="error" :title="requestError" :closable="false" />
      <el-empty v-else-if="myRequests.length === 0" description="暂无申请" />
      <div v-for="r in myRequests" :key="r.id" class="request-item">
        <div class="ri-head">
          <span class="ri-no">{{ r.requestNo }}</span>
          <el-tag size="small" :type="statusType(r.status)">{{ r.statusLabel }}</el-tag>
        </div>
        <div class="ri-title">{{ r.title }}</div>
        <div class="ri-meta">
          提交于 {{ formatDateTime(r.submittedAt) }}
          <span v-if="r.currentApproverName"> · 当前审批人 {{ r.currentApproverName }}</span>
        </div>
        <div v-if="r.decisionComment" class="ri-comment">意见：{{ r.decisionComment }}</div>
        <template v-if="focusedRequest">
          <p>申请原因 · {{ r.reason }}</p>
          <ExecutionReceipt :payload="r.payload" />
        <CourseChangeComparison :payload="r.payload" :status="r.status" />
          <ol class="receipt-steps"><li v-for="step in r.steps" :key="step.stepNo">
            {{ step.roleLabel }} · {{ step.approverName }} · {{ stepLabel(step.status) }}
            <small v-if="step.decidedAt"> {{ formatDateTime(step.decidedAt) }}</small>
            <span v-if="step.comment"> · {{ step.comment }}</span>
          </li></ol>
          <p v-if="r.decidedAt">办结时间 · {{ formatDateTime(r.decidedAt) }}</p>
        </template>
        <div class="ri-actions">
          <el-button v-if="!focusedRequest" size="small" @click="openRequests(r.id)">查看回执</el-button>
          <el-button v-if="r.status === 'PENDING' && r.canCancel" size="small"
                     @click="cancelById(r)">撤回</el-button>
          <el-button v-if="r.status === 'REJECTED'" size="small" type="primary" @click="reapply(r)">重提</el-button>
        </div>
      </div>
    </el-drawer>

    <CoursePlanDialog v-if="planInput" v-model="planVisible" :course="planInput.course"
                      :initial-day="planInput.day" :initial-period="planInput.period"
                      @locate="locatePlanCourse" />
    <ApprovalFormDialog v-model="formVisible" :type="formType" :course="formCourse"
                        :keyword="formKeyword" :initial-reason="formReason"
                        @success="onFormSuccess" />
  </div>
</template>

<script setup>
import { ref, reactive, watch, nextTick, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { aiApi, approvalApi, courseApi, selectionApi, studentApi } from '../../api'
import { CURRENT_SEMESTER } from '../../utils/semester'
import { getToken, getRole } from '../../utils/auth'
import { formatDateTime } from '../../utils/format'
import { chatIntent } from '../../utils/chatIntent'
import ExecutionReceipt from '../../components/ai/ExecutionReceipt.vue'
import CourseChangeComparison from '../../components/ai/CourseChangeComparison.vue'
import CoursePlanDialog from '../../components/CoursePlanDialog.vue'
import ConversationSidebar from '../../components/ai/ConversationSidebar.vue'
import MessageBubble from '../../components/ai/MessageBubble.vue'
import SuggestionStrip from '../../components/ai/SuggestionStrip.vue'
import ApprovalFormDialog from '../../components/ai/ApprovalFormDialog.vue'

const admin = getRole() === 'ADMIN'
const quickQuestions = admin ? ['退课需要什么条件？', '请假审批流程是什么？'] : [
  '最近哪些事跟我有关？',
  '我这学期选了几门课？',
  '我的平均绩点是怎么计算出来的？',
  '如果退掉离散数学，学分还剩多少？',
  '帮我把离散数学退掉',
  '下周一到周四住院，需要办什么？',
  '推荐周三下午的课',
  '我离毕业还差哪些课？',
  '挂科了怎么办？',
  '通识选修学分够了吗？',
  '我的申请到哪了'
]

const conversations = ref([])
const activeId = ref(null)
const convLoading = ref(false)
const messages = ref([])
const question = ref('')
const busy = ref(false)
const streaming = ref(false)
const thinking = ref(false)
const mode = ref('auto')
const suggestions = ref([])
const listRef = ref(null)
const conversationPanel = ref(null)
const focusedRequest = ref(null)
const requestLoading = ref(false)
const requestError = ref('')
let receiptVersion = 0
const requestsVisible = ref(false)
const myRequests = ref([])
const formVisible = ref(false)
const formType = ref('COURSE_DROP')
const formCourse = ref(null)
const formKeyword = ref('')
const formReason = ref('')
const knownCourses = ref([])
const planInput = ref(null)
const planVisible = ref(false)

function locatePlanCourse(course) {
  planVisible.value = false
  router.push({ path: '/courses', query: { focus: course.name, courseId: course.id } })
}

function openCoursePlan(question) {
  const planning = /试算|换班方案|换课方案|选课方案/.test(question)
    || /想上|想选/.test(question) && /留给|预留|留空|空出|尽量别动/.test(question)
  if (!planning) return false
  const matches = knownCourses.value.filter(c => c.semester === CURRENT_SEMESTER && c.name && question.includes(c.name))
  if (!matches.length || matches.some(c => c.name !== matches[0].name)) return false
  const reserved = question.match(/(?:周|星期)([一二三四五六日天])(上午|下午|晚上|全天)?(?:要|想|需要)?(?:留给|预留|留空|空出)/)
    || question.match(/(?:留出|空出|预留)(?:周|星期)([一二三四五六日天])(上午|下午|晚上|全天)?/)
  const day = reserved?.[1]?.replace('天', '日') || ''
  const period = { 上午: '1-4', 下午: '5-8', 晚上: '9-99' }[reserved?.[2]] || '1-99'
  planInput.value = { course: matches[0], day, period }
  planVisible.value = true
  return true
}
const router = useRouter()
const route = useRoute()
let abortCtrl = null

onMounted(async () => {
  await Promise.all([loadConversations(), loadSuggestions(), loadKnownCourses()])
  const saved = Number(localStorage.getItem('sc_active_conversation'))
  if (saved && conversations.value.some((c) => c.id === saved)) {
    await selectConversation(saved)
  } else if (conversations.value.length > 0) {
    await selectConversation(conversations.value[0].id)
  }
  const q = String(route.query.q || '').trim()
  if (q) {
    question.value = q
    nextTick(() => document.querySelector('.input-bar textarea')?.focus())
  }
})

onBeforeUnmount(() => {
  if (abortCtrl) abortCtrl.abort()
})

async function loadConversations() {
  convLoading.value = true
  try {
    conversations.value = await aiApi.conversations()
  } catch { /* 拦截器已提示 */ } finally {
    convLoading.value = false
  }
}

async function loadSuggestions() {
  try {
    suggestions.value = await aiApi.suggestions()
  } catch { suggestions.value = [] }
}

async function loadKnownCourses() {
  try {
    knownCourses.value = await courseApi.list()
  } catch {
    knownCourses.value = []
  }
}

function findCourse(q) {
  const matches = knownCourses.value.filter(c => c.name && q.includes(c.name))
  return matches.length === 1 ? matches[0] : null
}

function openApprovalForm(type, course, reason = '') {
  formType.value = type
  formCourse.value = course || null
  formKeyword.value = course?.name || ''
  formReason.value = reason || ''
  formVisible.value = true
}

function onFormSuccess(view) {
  messages.value.push({
    role: 'ai',
    content: '申请已提交，等待审批。审批通过后系统才会真正执行；你可以在「我的申请」里跟踪进度。',
    sources: [],
    cards: [{ cardType: 'request_status', ...view }]
  })
  scrollBottom()
  loadSuggestions()
  loadConversations()
}

/** 结果卡上的跳转按钮：课程/成绩/公告走路由，我的申请打开抽屉 */
function onCardNavigate(action) {
  if (!action) return
  if (action.action === 'openRequests') {
    openRequests()
    return
  }
  if (action.path) {
    router.push({ path: action.path, query: action.query || {} })
  }
}

async function selectConversation(id) {
  activeId.value = id
  localStorage.setItem('sc_active_conversation', id)
  try {
    const list = await aiApi.messages(id)
    messages.value = list.map((m) => ({
      role: m.role === 'user' ? 'user' : 'ai',
      content: m.content || '',
      sources: m.sources || [],
      cards: (m.cards || []).map(card => ({ ...card, historical: true })),
      logId: m.logId || null,
      rating: m.rating ?? null
    }))
    await refreshRequestCards()
    scrollBottom()
  } catch {
    messages.value = []
  }
}

/** 用“我的申请”刷新会话里的申请状态：已审批的草稿标记为已提交，状态卡同步最新状态 */
async function refreshRequestCards() {
  let list = []
  try {
    list = await approvalApi.mine()
  } catch {
    return
  }
  const byId = new Map(list.map((r) => [r.id, r]))
  for (const m of messages.value) {
    for (const c of (m.cards || [])) {
      if (c.cardType === 'request_status' && byId.has(c.id)) {
        Object.assign(c, byId.get(c.id), { cardType: 'request_status' })
      }
      if (c.cardType === 'approval_draft' && !c.submitted) {
        const match = list.find((r) => r.title === c.title && r.reason === c.reason
          && r.status !== 'CANCELLED')
        if (match) {
          c.submitted = true
          c.requestId = match.id
        }
      }
    }
  }
}

function newChat() {
  activeId.value = null
  localStorage.removeItem('sc_active_conversation')
  messages.value = []
  question.value = ''
}

async function renameConversation(id, title) {
  await aiApi.renameConversation(id, title)
  await loadConversations()
  ElMessage.success('已重命名')
}

async function deleteConversation(id) {
  await aiApi.deleteConversation(id)
  if (activeId.value === id) newChat()
  await loadConversations()
  ElMessage.success('已删除')
}

function askQuick(q) {
  question.value = q
  send()
}

function onEnter(e) {
  if (!e.shiftKey) send()
}

async function compareDrop(q) {
  const me = await studentApi.me()
  const [courses, selections] = await Promise.all([courseApi.list(), selectionApi.list(me.id)])
  const mine = new Map(selections.filter(s => s.status === 1).map(s => [s.courseId, s]))
  const current = courses.filter(c => c.semester === CURRENT_SEMESTER && mine.has(c.id))
  const named = current.filter(c => q.includes(c.name))
  if (named.length === 1) {
    const c = named[0]
    if (mine.get(c.id).score != null) return { content: `《${c.name}》已有成绩，当前不能申请退课。` }
    const preview = await approvalApi.preview({ type: 'COURSE_DROP', courseId: c.id })
    return { cards: [{ cardType: 'course_change', payload: preview.payload }], content: '这是提交前的比较。你可以保留课程，也可以在课程页继续申请。' }
  }
  const eligible = (named.length ? named : current).filter(c => mine.get(c.id).score == null)
  return { content: named.length ? '同名教学班有多项，请到课程页核对后再预览。' : '你可以在课程页选择以下课程，查看退课影响。',
    cards: [{ cardType: 'page_preview', title: eligible.length ? '可预览的课程' : '当前没有可退课程',
      items: eligible.map(c => ({ title: c.name, meta: `教学班 #${c.id} · ${c.scheduleTime || '未排课'}` })),
      actions: eligible.map(c => ({ label: `查看 ${c.name} #${c.id}`, path: '/courses', query: { courseId: c.id, focus: c.name } })) }] }
}

async function send() {
  const q = question.value.trim()
  if (!q || busy.value) return
  question.value = ''

  // 办事类意图不交给模型猜参数：直接开表单 / 跳选课页
  const compound = /待办|哪些事.{0,6}我有关|跟我有关|与我有关|我的提醒|哪些通知适合我|住院|病假|请假|请.{0,6}天假|缺考|不能到校|无法到校|缓考|改分|(?:改|调).{0,10}(?:成绩|分数)|(?:成绩|分数).{0,8}(?:改|调|提高)|(?:发布|发送|群发).{0,10}(?:通知|公告|校历|调休|考试安排)/.test(q)
  const intent = admin || compound ? 'unified' : chatIntent(q)
  if (!admin && !compound && openCoursePlan(q)) {
    messages.value.push({ role: 'user', content: q }, { role: 'ai', content: '已打开选课试算，可在窗口中核对并调整预留时间。' })
    scrollBottom()
    return
  }
  if (intent === 'compare') {
    messages.value.push({ role: 'user', content: q })
    busy.value = true
    try { messages.value.push({ role: 'ai', ...await compareDrop(q) }) }
    catch { messages.value.push({ role: 'ai', content: '未能读取课程影响，可在课程页重试预览。' }) }
    finally { busy.value = false; scrollBottom() }
    return
  }
  // 详细申请交给模型提取参数；固定快捷入口保持在模型离线时可用。
  const detailed = /原因|因为|由于/.test(q)
  const action = mode.value === 'auto' && !detailed ? intent : null
  if (intent === 'clarify' && mode.value !== 'qa') {
    // 追问按意图区分：退课问课程，请假问时间与事由
    const askingDrop = /退/.test(q)
    messages.value.push({ role: 'user', content: q }, {
      role: 'ai',
      content: askingDrop
        ? '要退哪门课？把课程名一起说，例如“帮我把离散数学退掉”。'
        : '请假起止时间与事由是什么？例如“我明天起请两天假，因为发烧”。'
    })
    scrollBottom()
    return
  }
  if (action === 'drop' || action === 'leave') {
    messages.value.push({ role: 'user', content: q })
    const course = action === 'drop' ? findCourse(q) : null
    const reasonMatch = q.match(/原因(?:是|为|：|:)\s*(.+)$/)
    const initialReason = reasonMatch ? reasonMatch[1].trim() : ''
    openApprovalForm(action === 'drop' ? 'COURSE_DROP' : 'LEAVE', course, initialReason)
    messages.value.push({
      role: 'ai',
      content: action === 'drop'
        ? '已为你打开退课申请表单：选择课程、填写原因，确认后提交给任课教师审批。'
        : '已为你打开请假申请表单：选择起止日期、填写原因，确认后提交给辅导员审批。',
      sources: [],
      cards: []
    })
    scrollBottom()
    return
  }
  if (action === 'select') {
    messages.value.push({ role: 'user', content: q })
    busy.value = true
    thinking.value = true
    scrollBottom()
    try {
      const course = findCourse(q)
      const res = await aiApi.courseOptions({
        message: q,
        conversationId: activeId.value,
        courseName: course?.name || null
      })
      messages.value.push({
        role: 'ai',
        content: res?.answer || '',
        sources: [],
        cards: res?.cards || []
      })
      if (res?.conversationId) {
        activeId.value = res.conversationId
        localStorage.setItem('sc_active_conversation', res.conversationId)
      }
    } catch {
      messages.value.push({
        role: 'ai',
        content: '暂时无法获取课程列表，请稍后重试。',
        sources: [],
        cards: []
      })
    } finally {
      busy.value = false
      thinking.value = false
      scrollBottom()
      loadConversations()
      loadSuggestions()
    }
    return
  }

  messages.value.push({ role: 'user', content: q })
  const answer = reactive({ role: 'ai', content: '', sources: [], cards: [], logId: null, rating: null, streaming: false })
  messages.value.push(answer)
  busy.value = true
  scrollBottom()
  try {
    // detailed（已给出原因/细节）走模型问答，不再进工具层重复追问
    const useTools = !detailed && (
      (mode.value !== 'qa' && ['drop', 'leave', 'tools', 'select'].includes(intent))
      || (mode.value === 'action' && !['information', 'eligibility'].includes(intent))
    )
    if (compound || useTools) await runAction(q, answer)
    else await runStream(q, answer)
  } finally {
    busy.value = false
    streaming.value = false
    thinking.value = false
    scrollBottom()
    loadConversations()
    loadSuggestions()
  }
}

async function runAction(q, answer) {
  thinking.value = true
  try {
    const res = await aiApi.unified(q, activeId.value)
    answer.content = res?.answer || ''
    answer.sources = res?.sources || []
    answer.cards = res?.cards || []
    // 满意度评价用：后端在响应体顶层返回该条回答的日志 id
    if (res?.logId) answer.logId = res.logId
    if (res?.conversationId) {
      activeId.value = res.conversationId
      localStorage.setItem('sc_active_conversation', res.conversationId)
    }
  } catch (e) {
    answer.content = e.response?.data?.message || '处理失败，请稍后重试。'
  } finally {
    thinking.value = false
  }
}

async function runStream(q, answer) {
  streaming.value = true
  thinking.value = true
  answer.streaming = true
  abortCtrl = new AbortController()
  try {
    const resp = await fetch('/api/ai/chat/stream', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${getToken()}` },
      body: JSON.stringify({ message: q, conversationId: activeId.value }),
      signal: abortCtrl.signal
    })
    if (resp.status === 401 || resp.status === 403) {
      ElMessage.error('登录已过期，请重新登录')
      router.push('/login')
      return
    }
    if (!resp.ok) throw new Error(`HTTP ${resp.status}`)
    const reader = resp.body.getReader()
    const decoder = new TextDecoder()
    let buf = ''
    let eventName = ''
    let dataLines = []
    let finished = false

    const handleEvent = (name, data) => {
      if (name === 'meta') {
        try {
          const obj = JSON.parse(data)
          answer.sources = obj.sources || []
          answer.provider = obj.provider || ''
          answer.model = obj.model || ''
          if (obj.conversationId) {
            activeId.value = obj.conversationId
            localStorage.setItem('sc_active_conversation', obj.conversationId)
          }
        } catch { /* ignore */ }
      } else if (name === 'delta') {
        thinking.value = false
        // 正文原样累加：后端换行被拆成多条 data: 行，拼回 \n 后不得再 trim
        answer.content += data
        scrollBottom()
      } else if (name === 'card') {
        try { answer.cards.push(JSON.parse(data)) } catch { /* ignore */ }
      } else if (name === 'error') {
        answer.content += (answer.content ? '\n' : '') + data
        ElMessage.error(data)
      } else if (name === 'done') {
        finished = true
        // done 事件携带本次回答的 logId / conversationId，供满意度评价使用
        try {
          const obj = JSON.parse(data)
          if (obj?.logId) answer.logId = obj.logId
          if (obj?.conversationId) {
            activeId.value = obj.conversationId
            localStorage.setItem('sc_active_conversation', obj.conversationId)
          }
        } catch { /* done 可能不带数据 */ }
      }
    }
    const flushEvent = () => {
      if (dataLines.length === 0) { eventName = ''; return }
      const name = eventName || 'message'
      const data = dataLines.join('\n')
      dataLines = []
      eventName = ''
      handleEvent(name, data)
    }

    while (!finished) {
      const { done, value } = await reader.read()
      if (done) break
      buf += decoder.decode(value, { stream: true })
      const lines = buf.split('\n')
      buf = lines.pop()
      for (const raw of lines) {
        const line = raw.endsWith('\r') ? raw.slice(0, -1) : raw // 只去行尾 \r，不 trim
        if (line === '') { flushEvent(); if (finished) break; continue }
        if (line.startsWith('event:')) { eventName = line.slice(6).trim(); continue }
        if (line.startsWith('data:')) { dataLines.push(line.slice(5).replace(/^ /, '')); continue }
        // 注释行（:）与未知字段按 SSE 规范忽略
      }
    }
    flushEvent()
    try { await reader.cancel() } catch { /* 已关闭 */ }
    if (!answer.content) answer.content = '没有生成内容，请重试。'
  } catch (err) {
    if (err.name === 'AbortError') {
      answer.content += (answer.content ? '\n\n' : '') + '(已停止生成)'
    } else {
      answer.content += (answer.content ? '\n\n' : '') + '(连接中断，请重试)'
    }
  } finally {
    streaming.value = false
    thinking.value = false
    answer.streaming = false
    abortCtrl = null // 复位，避免下次请求复用已 abort 的 controller
  }
}

function stopStream() {
  const ctrl = abortCtrl
  if (ctrl) ctrl.abort()
}

function submitDraft(card) {
  const p = card.payload || {}
  if (['LEAVE', 'DEFER'].includes(card.type)) return router.push('/exams')
  openApprovalForm(card.type, { id: p.courseId, name: p.courseName, scheduleTime: p.scheduleTime }, p.reason || card.reason)
}

function dismissDraft(card) {
  card.dismissed = true
}

async function cancelRequest(card) {
  try {
    const view = await approvalApi.cancel(card.id)
    Object.assign(card, view, { cardType: 'request_status' })
    ElMessage.success('已撤回')
    loadSuggestions()
    loadConversations()
  } catch { /* 拦截器已提示 */ }
}

async function openRequests(id = null) {
  const version = ++receiptVersion
  focusedRequest.value = id
  requestsVisible.value = true
  myRequests.value = []
  requestLoading.value = true
  requestError.value = ''
  try {
    const records = id ? [await approvalApi.detail(id)] : await approvalApi.mine()
    if (version === receiptVersion) myRequests.value = records
  } catch {
    if (version === receiptVersion) requestError.value = id ? '无法读取这份申请，可返回全部申请重新查看。' : '申请列表读取失败，请重试。'
  } finally {
    if (version === receiptVersion) requestLoading.value = false
  }
}

function stepLabel(status) {
  return { APPROVED: '已通过', REJECTED: '已拒绝', PENDING: '待处理', WAITING: '等待上一步', CANCELLED: '已取消', SKIPPED: '已跳过' }[status] || status
}

function clearRequestLink() {
  if (!route.query.requestId && !route.query.requests) return
  const query = { ...route.query }
  delete query.requestId
  delete query.requests
  router.replace({ path: route.path, query })
}

watch(() => [route.query.requestId, route.query.requests], ([id, all]) => {
  if (id && /^\d+$/.test(id)) openRequests(id)
  else if (all === '1') openRequests()
}, { immediate: true })

async function cancelById(r) {
  try {
    Object.assign(r, await approvalApi.cancel(r.id))
    ElMessage.success('已撤回')
    loadSuggestions()
    loadConversations()
  } catch { /* 拦截器已提示 */ }
}

function reapply(item) {
  requestsVisible.value = false
  if (['LEAVE', 'DEFER'].includes(item.type)) return router.push('/exams')
  const title = item.title || ''
  question.value = `我想重新提交「${title}」，原因是：`
  nextTick(() => {
    const el = document.querySelector('.input-bar textarea')
    if (el) el.focus()
  })
}

function statusType(status) {
  return {
    PENDING: 'warning',
    APPROVED: 'success',
    REJECTED: 'danger',
    CANCELLED: 'info',
    EXPIRED: 'info',
    FAILED: 'danger'
  }[status] || 'info'
}

function scrollBottom() {
  nextTick(() => {
    if (listRef.value) listRef.value.scrollTop = listRef.value.scrollHeight
  })
}
</script>

<style scoped>
.ai-workspace { display: flex; height: calc(100vh - 136px); min-height: 520px;
  background: var(--sc-surface); border: 1px solid var(--sc-border); border-radius: var(--sc-radius); overflow: hidden; }
.chat-main { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.chat-head { display: flex; align-items: center; justify-content: space-between; gap: 12px;
  padding: 14px 20px; border-bottom: 1px solid var(--sc-border); background: var(--sc-surface); }
.head-left { display: flex; align-items: center; gap: 16px; flex-wrap: wrap; }
.assistant-name { font-family: var(--sc-font-serif); font-size: 17px; font-weight: 600; color: var(--sc-text); }
.assistant-name span { font-family: var(--sc-font-sans); font-size: 10.5px; color: var(--sc-faint); font-weight: 400; margin-left: 6px; }
.head-actions { display: flex; gap: 8px; }
.msg-list { flex: 1; overflow-y: auto; padding: 16px 20px 8px; background: var(--sc-surface); }
.welcome { max-width: 720px; margin: 0 auto; padding: clamp(20px, 4vh, 48px) 12px 24px; }
.welcome-icon { width: 44px; height: 44px; border-radius: 12px; background: var(--sc-primary-soft); color: var(--sc-primary); display: grid; place-items: center; font-size: 24px; }
.welcome h3 { font-size: clamp(22px, 2.1vw, 32px); margin: 16px 0 8px; }
.welcome p { color: var(--sc-muted); font-size: 14px; margin: 0; line-height: 1.7; }
.welcome-chips { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-top: 20px; }
.chip { display: flex; justify-content: space-between; align-items: center; gap: 8px; text-align: left; padding: 12px; line-height: 1.5; color: var(--sc-regular); background: var(--sc-surface-2); border: 1px solid var(--sc-border); border-radius: var(--sc-radius-sm); }
.chip .el-icon { flex: none; color: var(--sc-primary); }
.chip:hover { background: var(--sc-primary-soft); border-color: var(--sc-primary-3); }
.msg { display: flex; margin-bottom: 16px; }
.msg.ai { justify-content: flex-start; }
.avatar { width: 32px; height: 32px; border-radius: 50%; display: flex; align-items: center;
  justify-content: center; color: #fffdf8; flex-shrink: 0; font-size: 11px; font-weight: 600;
  margin-top: 2px; }
.avatar.ai { background: var(--sc-success); }
.bubble { padding: 10px 14px; border-radius: 2px; background: var(--sc-surface-2); border: 1px solid var(--sc-border);
  color: var(--sc-text); line-height: 1.8; font-size: 13px; }
.typing span { display: inline-block; width: 6px; height: 6px; border-radius: 50%;
  background: var(--sc-faint); margin: 0 2px; animation: blink 1.2s infinite; }
.typing span:nth-child(2) { animation-delay: .2s } .typing span:nth-child(3) { animation-delay: .4s }
@keyframes blink { 0%, 80%, 100% { opacity: .2 } 40% { opacity: 1 } }
.input-bar { display: flex; padding: 12px 16px; border-top: 1px solid var(--sc-border); background: var(--sc-surface); }
.send-btn { height: 56px; margin-left: 10px; min-width: 96px; }
.request-item { border-bottom: 1px solid var(--sc-border); padding: 12px 4px; }
.ri-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.ri-no { font-size: 10.5px; color: var(--sc-faint); }
.ri-title { font-family: var(--sc-font-serif); font-weight: 600; color: var(--sc-text); margin-top: 6px; font-size: 14px; }
.ri-meta { font-size: 11px; color: var(--sc-muted); margin-top: 4px; }
.ri-comment { font-size: 11px; color: var(--sc-accent); background: var(--sc-accent-soft); border-radius: 2px;
  padding: 5px 8px; margin-top: 6px; }
.ri-actions { margin-top: 8px; }
.mobile-history { display: none; }
.receipt-steps { padding-left: 22px; line-height: 1.8; }
@media (max-width: 900px) {
  .mobile-history { display: inline-flex; }
  .ai-workspace { height: calc(100vh - 122px); border-radius: var(--sc-radius); }
  .chat-head { padding: 10px 12px; flex-direction: column; align-items: stretch; gap: 9px; }
  .head-left { gap: 8px; flex-direction: column; align-items: flex-start; }
  .assistant-name { font-size: 15px; }
  .assistant-name span { display: none; }
  .head-actions { justify-content: flex-end; flex-wrap: wrap; }
  .mode-switch { display: flex; width: 100%; }
  .mode-switch :deep(.el-radio-button) { flex: 1; }
  .mode-switch :deep(.el-radio-button__inner) { width: 100%; }
  .msg-list { padding: 12px; }
  .send-btn { min-width: 72px; }
  .welcome { padding: 14px 12px 6px; }
  .welcome-icon, .welcome p { display: none; }
  .welcome h3 { font-size: 18px; margin-bottom: 4px; }
  .welcome-chips { grid-template-columns: 1fr; margin-top: 10px; }
  .welcome-chips .chip { font-size: 13px; padding: 8px 12px; }
}
@media (max-width: 760px) {
  .ai-workspace { height: calc(100dvh - 146px - env(safe-area-inset-bottom)); min-height: 300px; }
}
</style>
