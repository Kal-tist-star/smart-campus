<template>
  <section class="impact" aria-label="请假与考试核对">
    <header>
      <strong>{{ calendar ? '我的考试日历' : '请假影响核对' }}</strong>
      <el-button text type="primary" :loading="loading" @click="refresh">刷新核对</el-button>
    </header>
    <div v-if="!calendar" class="dates">
      <label>开始日期<input type="date" v-model="start" /></label>
      <label>结束日期<input type="date" v-model="end" /></label>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-else-if="loading">正在核对本人安排…</p>
    <div v-else-if="data" aria-live="polite">
      <small>{{ data.semester }} · 本人名单 · {{ time(data.computedAt) }} 核对</small>
      <p v-for="issue in data.issues" :key="issue" role="alert">{{ issue }}</p>
      <div :class="{ columns: !calendar }">
        <section v-if="!calendar">
          <h3><el-icon><Calendar /></el-icon>受影响课次 · {{ data.issues?.some(x => /课次|日历/.test(x)) ? '待核实' : data.lessons.length }}</h3>
          <div v-for="l in data.lessons" :key="l.date + l.courseId + l.section" class="lesson">
            <b>{{ l.date.slice(5) }}　{{ l.name }}</b>
            <small>第 {{ l.section }} 节 · {{ l.room }} · V{{ l.version }}</small>
          </div>
          <p>{{ data.leaveRule }}</p>
          <p>{{ data.approvers.join(' → ') }}</p>
          <p v-for="item in data.overlaps" :key="item">已有申请 · {{ item }}</p>
          <el-button v-if="!data.overlaps.length && !data.issues.length" type="primary" @click="open(null)">预览请假</el-button>
        </section>
        <section>
          <h3><el-icon><Clock /></el-icon>{{ calendar ? '已发布场次' : '考试核对' }} · {{ data.issues?.some(x => x.includes('考试')) ? '待核实' : data.exams.length }}</h3>
          <p v-for="c in data.conflicts" :key="c.first + c.second" role="alert">
            {{ c.first }} 与 {{ c.second }} 重叠 {{ c.minutes }} 分钟 · {{ time(c.start) }} 至 {{ time(c.end) }}
          </p>
          <p v-if="!data.exams.length && !data.issues?.some(x => x.includes('考试'))">
            {{ calendar ? '当前学期' : '该区间' }}暂无本人已发布场次
          </p>
          <article v-for="e in data.exams" :key="e.id">
            <b>{{ e.name }} · {{ e.kind }}</b>
            <small>{{ e.batch }} · 场次 #{{ e.id }} · V{{ e.version }}</small>
            <p v-if="e.start">{{ time(e.start) }} – {{ time(e.end).slice(11) }}<br>{{ e.campus }} · {{ e.room }}</p>
            <p v-if="e.dateLimit">缓考截止 {{ time(e.deadline) || e.dateLimit }}</p>
            <small v-if="e.channel">{{ e.channel }}</small>
            <small v-if="e.chain.length">{{ e.chain.map(x => x.roleLabel + ' · ' + x.approverName).join(' → ') }}</small>
            <p class="state">缓考 · {{ states[e.status] || '未提交' }}</p>
            <template v-if="!['APPROVED', 'PENDING'].includes(e.status)">
              <p v-if="e.manual">{{ e.manual }}</p>
              <el-button v-else plain type="primary" @click="open(e)">预览缓考</el-button>
            </template>
          </article>
        </section>
      </div>
      <details v-if="data.policy">
        <summary>查看制度依据 · {{ data.policy.version }}</summary>
        <p>{{ data.policy.excerpt }}</p>
        <a :href="data.policy.source" target="_blank" rel="noopener noreferrer">{{ data.policy.paragraph }} ↗</a>
        <small>{{ data.policy.audience }} · {{ data.policy.from }} 至 {{ data.policy.to }} · {{ data.policy.reviewer }}</small>
      </details>
      <p v-else>未能核对制度，请联系学院。</p>
    </div>
    <footer>
      <router-link v-if="!calendar" to="/exams">考试日历</router-link>
      <router-link to="/ai?requests=1">我的申请与回执</router-link>
      <small v-if="card.eventId">事件 #{{ card.eventId }} · {{ card.model || '本地规则' }}{{ card.offline ? '（模型离线）' : '' }}</small>
    </footer>
    <ApprovalFormDialog v-model="visible" :type="exam ? 'DEFER' : 'LEAVE'" :exam="exam"
      :dates="[start, end]" :initial-reason="card.reason || ''" @success="submitted" />
  </section>
</template>

<script setup>
import { ref, watch, onMounted } from 'vue'
import { examApi } from '../../api'
import ApprovalFormDialog from './ApprovalFormDialog.vue'
const props = defineProps({ card: { type: Object, default: () => ({}) }, calendar: Boolean })
const emit = defineEmits(['success'])
const start = ref(props.card.startDate || '')
const end = ref(props.card.endDate || '')
const data = ref(null)
const loading = ref(false)
const error = ref('')
const visible = ref(false)
const exam = ref(null)
const states = { PENDING: '待审批', APPROVED: '已登记', REJECTED: '已拒绝', CANCELLED: '已撤回', EXPIRED: '已过期' }
const time = v => v?.replace('T', ' ').slice(0, 16) || ''
let version = 0
function open(e) {
  exam.value = e
  visible.value = true
}
function submitted(view) {
  emit('success', view)
  refresh()
}
async function refresh() {
  const seq = ++version
  data.value = null
  error.value = ''
  loading.value = false
  if (!props.calendar && (!start.value || !end.value || start.value > end.value)) {
    error.value = '请选择有效起止日期，首尾都计入请假天数。'
    return
  }
  loading.value = true
  try {
    const next = props.calendar ? await examApi.mine() : await examApi.impact(start.value, end.value)
    if (seq === version) data.value = next
  } catch (e) {
    if (seq === version) error.value = e.response?.data?.message || '未能核对安排，请刷新重试。'
  } finally {
    if (seq === version) loading.value = false
  }
}
watch([start, end], refresh, { flush: 'sync' })
onMounted(() => {
  if (props.card.impact && !props.card.historical) data.value = props.card.impact
  else refresh()
})
</script>

<style scoped>
.impact { margin-top: 10px; background: var(--sc-surface); border: 1px solid var(--sc-border); border-radius: var(--sc-radius);
  padding: clamp(12px, 1.5vw, 22px); line-height: 1.65; color: var(--sc-regular); font-size: 14px; overflow-wrap: anywhere; container-type: inline-size; }
header, footer, h3 { display: flex; align-items: center; gap: 8px; }
header { justify-content: space-between; }
strong { font: 600 18px var(--sc-font-serif); color: var(--sc-text); }
h3 { margin: 12px 0; font-size: 15px; color: var(--sc-primary); }
p { margin: 8px 0; }
small { display: block; font-size: 12px; color: var(--sc-muted); }
.dates, .columns { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 18px; margin: 12px 0; }
input { box-sizing: border-box; width: 100%; min-width: 0; display: block; border: 1px solid var(--sc-border-strong);
  background: var(--sc-surface); color: var(--sc-text); border-radius: 5px; padding: 6px; font: inherit; }
.lesson, article { padding: 8px 12px; margin-bottom: 6px; background: var(--sc-primary-soft); border-left: 3px solid var(--sc-primary-3); }
article { background: var(--sc-surface-2); border-color: var(--sc-accent); }
.state { color: var(--sc-accent); font-weight: 600; }
[role=alert] { color: var(--sc-danger); }
details, footer { padding-top: 12px; margin-top: 12px; border-top: 1px solid var(--sc-border); }
summary { cursor: pointer; }
a, summary { color: var(--sc-primary); }
footer { flex-wrap: wrap; gap: 14px; font-size: 13px; }
@container (max-width: 480px) {
  .columns { grid-template-columns: 1fr; gap: 4px; }
  .dates { gap: 6px; font-size: 12px; }
}
@container (max-width: 300px) { .dates { grid-template-columns: 1fr; } }
</style>
