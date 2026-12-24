<template>
  <div class="approval-page">
    <div class="sc-page-head">
      <div>
        <h1 class="sc-page-title">审批中心</h1>
        <p class="sc-page-sub">处理学生的退课、补选、请假和缓考申请。所有环节通过后，系统执行办理并通知学生。</p>
      </div>
      <el-button size="small" @click="reload">刷新</el-button>
    </div>

    <el-tabs v-model="tab" @tab-change="onTabChange">
      <el-tab-pane label="待我审批" name="pending" />
      <el-tab-pane label="我已处理" name="history" />
      <el-tab-pane v-if="isAdmin" label="全部申请" name="all" />
    </el-tabs>

    <section class="queue" v-loading="loading" aria-label="申请队列" :aria-busy="loading">
      <div v-if="loadFailed" class="queue-message" role="alert">
        <strong>申请列表加载失败</strong>
        <el-button @click="reload">重试</el-button>
      </div>
      <template v-else-if="rows.length">
        <div v-for="row in rows" :key="row.id" class="queue-item">
          <div class="queue-row" role="button" tabindex="0" @click="openDetail(row)"
               @keydown.enter="openDetail(row)">
            <span class="queue-copy">
              <strong>{{ row.title }}</strong>
              <span>{{ row.studentName }} · {{ row.reason || row.typeLabel }}</span>
              <small>{{ row.requestNo }} · {{ fmt(row.submittedAt) }}</small>
            </span>
            <span class="queue-status">
              <el-tag :type="statusType(row.status)" size="small">{{ row.statusLabel }}</el-tag>
              <span>{{ row.currentApproverName || '查看详情' }}</span>
              <el-button link type="primary" size="small" class="ai-toggle" @click.stop="toggleSummary(row)">
                {{ summaryOpen(row.id) ? '收起建议' : 'AI 建议' }}
              </el-button>
            </span>
            <el-icon><ArrowRight /></el-icon>
          </div>

          <el-collapse-transition>
            <div v-show="summaryOpen(row.id)" class="ai-summary">
              <div v-if="summaryOf(row.id).loading" class="sum-loading" role="status">
                <el-icon class="is-loading"><Loading /></el-icon> AI 正在分析这条申请…
              </div>
              <el-alert v-else-if="summaryOf(row.id).error" :title="summaryOf(row.id).error" type="warning"
                        :closable="false" show-icon>
                <el-button link @click="retrySummary(row)">重试</el-button>
              </el-alert>
              <template v-else-if="summaryOf(row.id).data">
                <div class="sum-stats">
                  <span><b>{{ summaryOf(row.id).data.stats?.total ?? 0 }}</b>申请总数</span>
                  <span><b>{{ summaryOf(row.id).data.stats?.withdraw ?? 0 }}</b>退课</span>
                  <span><b>{{ summaryOf(row.id).data.stats?.leave ?? 0 }}</b>请假</span>
                  <span><b>{{ summaryOf(row.id).data.stats?.supplement ?? 0 }}</b>补选</span>
                  <span><b>{{ summaryOf(row.id).data.stats?.approved ?? 0 }}</b>已通过</span>
                  <span><b>{{ summaryOf(row.id).data.stats?.rejected ?? 0 }}</b>已驳回</span>
                </div>
                <div class="sum-text">{{ summaryOf(row.id).data.summary || '暂无审批建议' }}</div>
                <div v-if="summaryOf(row.id).data.history?.length" class="sum-history">
                  <span class="sum-history-title">该学生近期申请</span>
                  <span v-for="(h, i) in summaryOf(row.id).data.history.slice(0, 5)" :key="i">
                    {{ fmt(h.time) }} · {{ h.title }} · {{ h.status }}
                  </span>
                </div>
              </template>
            </div>
          </el-collapse-transition>
        </div>
      </template>
      <el-empty v-else-if="!loading" :description="tab === 'pending' ? '没有等待你处理的申请' : '暂无申请记录'" />
    </section>

    <el-drawer v-model="detailVisible" title="申请详情" size="min(560px, 100vw)" @close="closeDetail">
      <div v-if="detailLoading" class="queue-message" role="status">正在读取申请…</div>
      <div v-else-if="detailError" class="queue-message" role="alert">
        <strong>{{ detailError }}</strong>
        <el-button @click="loadDetail(route.query.requestId)">重试</el-button>
      </div>
      <template v-else-if="detail">
        <div class="detail-head">
          <div>
            <div class="detail-no">{{ detail.requestNo }}</div>
            <div class="detail-title">{{ detail.title }}</div>
          </div>
          <el-tag :type="statusType(detail.status)">{{ detail.statusLabel }}</el-tag>
        </div>

        <div class="detail-grid">
          <div class="dg-label">学生</div>
          <div>{{ detail.studentName }}（{{ detail.studentNo }}）</div>
          <div class="dg-label">原因</div>
          <div>{{ detail.reason }}</div>
          <div v-if="detail.payload?.courseName" class="dg-label">课程</div>
          <div v-if="detail.payload?.courseName">{{ detail.payload.courseName }}</div>
          <div v-if="detail.payload?.startDate" class="dg-label">请假时间</div>
          <div v-if="detail.payload?.startDate">
            {{ detail.payload.startDate }} 至 {{ detail.payload.endDate }}
            <span v-if="detail.payload.days">（{{ detail.payload.days }} 天）</span>
          </div>
          <div class="dg-label">当前审批人</div>
          <div>{{ detail.currentApproverName || '—' }}</div>
        </div>

        <ExecutionReceipt :payload="detail.payload" />
        <CourseChangeComparison :payload="detail.payload" :status="detail.status" />
        <div class="section-label">审批链</div>
        <p v-if="!detail.steps?.length" class="dg-label">暂无审批环节记录</p>
        <el-timeline v-else class="timeline">
          <el-timeline-item v-for="s in detail.steps" :key="s.stepNo"
                            :timestamp="fmt(s.decidedAt)" :type="stepType(s.status)">
            <div class="step-line">
              <b>{{ s.roleLabel }}</b>
              <span class="step-name">{{ s.approverName }}</span>
              <el-tag size="small" :type="statusType(s.status)">{{ stepLabel(s.status) }}</el-tag>
            </div>
            <div v-if="s.comment" class="step-comment">{{ s.comment }}</div>
          </el-timeline-item>
        </el-timeline>

        <div v-if="detail.decisionComment" class="decision-comment">
          审批意见：{{ detail.decisionComment }}
        </div>

        <div v-if="detail.canApprove" class="detail-actions">
          <el-button type="success" @click="openDecision('approve')">通过</el-button>
          <el-button type="danger" plain @click="openDecision('reject')">拒绝</el-button>
        </div>
      </template>
    </el-drawer>

    <el-dialog v-model="decisionVisible" :title="decisionType === 'approve' ? '通过申请' : '拒绝申请'"
               width="min(420px, 94vw)">
      <el-input v-model="comment" type="textarea" :rows="3"
                :placeholder="decisionType === 'reject' ? '请填写拒绝意见（必填）' : '可填写审批意见'" />
      <template #footer>
        <el-button @click="decisionVisible = false">取消</el-button>
        <el-button :type="decisionType === 'approve' ? 'success' : 'danger'"
                   :loading="submitting" @click="submitDecision">确认</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { approvalApi } from '../../api'
import { getRole } from '../../utils/auth'
import ExecutionReceipt from '../../components/ai/ExecutionReceipt.vue'
import CourseChangeComparison from '../../components/ai/CourseChangeComparison.vue'

const router = useRouter()
const route = useRoute()
const isAdmin = getRole() === 'ADMIN'
const tab = ref('pending')
const rows = ref([])
const loading = ref(false)
const detailVisible = ref(false)
const detail = ref(null)
const decisionVisible = ref(false)
const decisionType = ref('approve')
const comment = ref('')
const submitting = ref(false)

const loadFailed = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
let queueVersion = 0
let detailVersion = 0

// ---- AI 审批摘要（任务#12）：只在点击时请求，结果按申请 id 缓存 ----
const aiPanels = reactive({})
const aiCache = new Map()

function summaryOf(id) {
  if (!aiPanels[id]) aiPanels[id] = { open: false, loading: false, error: '', data: null }
  return aiPanels[id]
}
function summaryOpen(id) { return !!aiPanels[id]?.open }

async function toggleSummary(row) {
  const panel = summaryOf(row.id)
  if (panel.open) { panel.open = false; return }
  panel.open = true
  if (panel.data) return
  if (aiCache.has(row.id)) { panel.data = aiCache.get(row.id); return }
  await fetchSummary(row.id)
}

async function retrySummary(row) {
  const panel = summaryOf(row.id)
  aiCache.delete(row.id)
  panel.data = null
  await fetchSummary(row.id)
}

async function fetchSummary(id) {
  const panel = summaryOf(id)
  panel.loading = true
  panel.error = ''
  try {
    const data = await approvalApi.aiSummary(id)
    if (data) {
      panel.data = data
      aiCache.set(id, data)
    } else {
      panel.error = '暂时没有可用的审批建议'
    }
  } catch (e) {
    panel.error = e?.response?.status === 429 ? '请求过于频繁，请稍后再试' : 'AI 建议读取失败，请稍后重试'
    if (e?.response?.status === 429) ElMessage.warning('请求过于频繁，请稍后再试')
  } finally {
    panel.loading = false
  }
}

/** 列表刷新时收起展开项，但保留结果缓存避免重复请求 */
function resetAiPanels() {
  for (const key of Object.keys(aiPanels)) delete aiPanels[key]
}

onMounted(reload)
watch(() => route.query.requestId, loadDetail, { immediate: true })

async function reload() {
  const version = ++queueVersion
  loading.value = true
  loadFailed.value = false
  rows.value = []
  resetAiPanels()
  try {
    const methods = { pending: approvalApi.pending, history: approvalApi.history, all: approvalApi.all }
    const result = await methods[tab.value]()
    if (queueVersion === version) rows.value = result || []
  } catch {
    if (queueVersion === version) loadFailed.value = true
  } finally {
    if (queueVersion === version) loading.value = false
  }
}

function onTabChange() {
  reload()
}

function openDetail(row) {
  router.push({ query: { ...route.query, requestId: String(row.id) } })
}

function closeDetail() {
  if (route.query.requestId == null) return
  const query = { ...route.query }
  delete query.requestId
  router.replace({ query })
}

async function loadDetail(id) {
  const version = ++detailVersion
  detail.value = null
  decisionVisible.value = false
  detailVisible.value = id != null
  detailError.value = ''
  detailLoading.value = false
  if (id == null) return
  if (!/^[1-9]\d*$/.test(String(id))) {
    detailError.value = '申请链接中的编号无效'
    return
  }
  detailLoading.value = true
  try {
    const result = await approvalApi.detail(id)
    if (detailVersion === version) {
      detail.value = result
      if (!result) detailError.value = '申请不存在或暂不可查看'
    }
  } catch {
    if (detailVersion === version) detailError.value = '未能读取这份申请，请检查访问权限或稍后重试'
  } finally {
    if (detailVersion === version) detailLoading.value = false
  }
}

function openDecision(type) {
  decisionType.value = type
  comment.value = ''
  decisionVisible.value = true
}

async function submitDecision() {
  if (decisionType.value === 'reject' && !comment.value.trim()) {
    ElMessage.warning('拒绝时必须填写审批意见')
    return
  }
  submitting.value = true
  try {
    if (decisionType.value === 'approve') {
      await approvalApi.approve(detail.value.id, comment.value)
      ElMessage.success('已通过')
    } else {
      await approvalApi.reject(detail.value.id, comment.value)
      ElMessage.success('已拒绝')
    }
    decisionVisible.value = false
    detailVisible.value = false
    await reload()
  } catch { /* 拦截器已提示 */ } finally {
    submitting.value = false
  }
}

function statusType(status) {
  return {
    PENDING: 'warning',
    WAITING: 'info',
    APPROVED: 'success',
    REJECTED: 'danger',
    CANCELLED: 'info',
    SKIPPED: 'info',
    EXPIRED: 'info',
    FAILED: 'danger'
  }[status] || 'info'
}

function stepType(status) {
  return status === 'APPROVED' ? 'success' : status === 'REJECTED' ? 'danger' : 'primary'
}

function stepLabel(status) {
  return {
    WAITING: '未开始',
    PENDING: '待审批',
    APPROVED: '已通过',
    REJECTED: '已拒绝',
    SKIPPED: '已跳过'
  }[status] || status
}

function fmt(t) {
  if (!t) return ''
  return String(t).replace('T', ' ').slice(0, 16)
}
</script>

<style scoped>
.approval-page { padding: 2px 0; }
.queue { min-height: 106px; background: var(--sc-surface); border: 1px solid var(--sc-border); border-radius: var(--sc-radius); }
.queue-item { border-bottom: 1px solid var(--sc-border); }
.queue-item:last-child { border-bottom: 0; }
.queue-row { display: flex; align-items: center; gap: 16px; width: 100%; padding: 16px 20px; text-align: left; border: 0; background: transparent; color: var(--sc-text); font: inherit; cursor: pointer; }
.queue-row:last-child { border-bottom: 0; }
.queue-row:hover { background: var(--sc-surface-2); }
.queue-copy, .queue-status { display: grid; gap: 5px; }
.queue-copy { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.queue-copy strong { font-size: 15px; }
.queue-copy span, .queue-status { color: var(--sc-muted); font-size: 13px; }
.queue-copy small { color: var(--sc-muted); font-size: 12px; }
.queue-status { justify-items: end; text-align: right; }
.ai-toggle { padding: 0; height: auto; font-size: 12px; }
.ai-summary { padding: 14px 20px 16px; background: var(--sc-surface-2); border-top: 1px dashed var(--sc-border); }
.sum-loading { display: flex; align-items: center; gap: 8px; color: var(--sc-muted); font-size: 13px; }
.sum-stats { display: flex; flex-wrap: wrap; gap: 8px 20px; color: var(--sc-muted); font-size: 12px; }
.sum-stats b { color: var(--sc-text); font-family: var(--sc-font-serif); font-size: 16px; margin-right: 4px; }
.sum-text { margin-top: 10px; color: var(--sc-regular); font-size: 13px; line-height: 1.8; white-space: pre-wrap; }
.sum-history { display: grid; gap: 3px; margin-top: 10px; color: var(--sc-faint); font-size: 12px; }
.sum-history-title { color: var(--sc-muted); margin-bottom: 2px; }
.queue-message { display: flex; align-items: center; justify-content: center; flex-wrap: wrap; gap: 12px; padding: 20px; color: var(--sc-muted); }
@media (max-width: 760px) {
  .queue-row { padding: 14px 12px; gap: 9px; }
  .queue-row > .el-icon { display: none; }
  .sc-page-sub { max-width: 32ch; }
}
.detail-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px;
  padding-bottom: 12px; border-bottom: 1px solid var(--sc-border); }
.detail-no { font-size: 11px; color: var(--sc-faint); }
.detail-title { font-family: var(--sc-font-serif); font-size: 16px; font-weight: 600; color: var(--sc-text); margin-top: 4px; }
.detail-grid { display: grid; grid-template-columns: 80px 1fr; gap: 8px 10px;
  margin: 14px 0; font-size: 13px; color: var(--sc-regular); line-height: 1.7; }
.dg-label { color: var(--sc-faint); }
.section-label { font-size: 11px; color: var(--sc-faint); letter-spacing: .04em; margin: 10px 0; }
.timeline { padding-left: 2px; }
.step-line { display: flex; align-items: center; gap: 8px; font-size: 13px; color: var(--sc-regular); }
.step-name { color: var(--sc-muted); }
.step-comment { font-size: 12px; color: var(--sc-accent); background: var(--sc-accent-soft);
  border-radius: 2px; padding: 5px 8px; margin-top: 5px; }
.decision-comment { margin-top: 8px; font-size: 12px; color: var(--sc-accent); background: var(--sc-accent-soft);
  border-radius: 2px; padding: 8px 10px; }
.detail-actions { display: flex; gap: 10px; margin-top: 18px; }
</style>
