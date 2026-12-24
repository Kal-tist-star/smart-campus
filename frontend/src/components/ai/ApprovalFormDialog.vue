<template>
  <el-dialog v-model="visible" :title="title" width="min(540px, 96vw)" top="5vh" append-to-body :close-on-click-modal="false" @open="onOpen">
    <el-form label-width="92px" class="approval-form">
      <el-form-item v-if="type === 'COURSE_DROP'" label="退课课程" required>
        <el-select v-model="courseId" filterable placeholder="选择要退的课程" style="width:100%"
                   @change="loadPreview">
          <el-option v-for="c in dropOptions" :key="c.id" :value="c.id"
                     :label="`${c.name}（教学班 #${c.id} · ${c.credit} 学分 · ${c.scheduleTime || '未排课'}）`" />
        </el-select>
        <div v-if="dropOptions.length === 0 && !previewError && !loadingCourses" class="form-hint">
          当前没有可退的课程（已退、已出成绩或非当前学期的课程不能退）
        </div>
      </el-form-item>

      <el-form-item v-if="type === 'COURSE_ADD'" label="补选课程" required>
        <div class="fixed-course">
          <b>{{ course?.name }}</b>
          <span>{{ course?.credit }} 学分 · {{ course?.scheduleTime || '未排课' }}</span>
        </div>
      </el-form-item>

      <el-form-item v-if="type === 'LEAVE'" label="请假时间" required>
        <span v-if="dates">{{ range[0] }} 至 {{ range[1] }}</span>
        <el-date-picker v-else v-model="range" type="daterange" value-format="YYYY-MM-DD"
                        start-placeholder="开始日期" end-placeholder="结束日期"
                        :disabled-date="disablePast" style="width:100%"
                        @change="loadPreview" />
        <div v-if="days > 0" class="form-hint">共 {{ days }} 天</div>
      </el-form-item>

      <el-form-item v-if="type === 'DEFER'" label="缓考场次">
        <b>{{ exam?.name }} · {{ preview?.payload?.examTime?.replace('T',' ') }}</b>
        <div>{{ preview?.payload?.room }} · {{ preview?.payload?.channel }}</div>
        <el-checkbox v-model="material">已按指定渠道交材料，因病需医院证明</el-checkbox>
      </el-form-item>
      <el-form-item label="申请原因" required>
        <div v-if="type !== 'DEFER'" class="reason-bar">
          <span class="reason-tip">AI 可按申请类型与已填信息生成草稿，生成后仍可修改</span>
          <el-button size="small" text type="primary" :loading="aiLoading" @click="generateReason">
            ✨ AI 生成理由
          </el-button>
        </div>
        <el-input v-model="reason" type="textarea" :rows="3" maxlength="200" show-word-limit
                  placeholder="请说明原因（必填，将展示给审批老师）" />
        <div v-if="suggestedReason" class="reason-draft" role="region" aria-label="AI 理由草稿">
          <strong>AI 理由草稿</strong>
          <p>{{ suggestedReason }}</p>
          <el-button size="small" :disabled="submitting" @click="adoptDraft">采用草稿</el-button>
          <el-button size="small" text @click="suggestedReason = ''">保留原文</el-button>
        </div>
      </el-form-item>

      <div v-if="previewLoading" class="preview-box">正在计算审批链与影响…</div>
      <div v-else-if="preview && !previewError" class="preview-box">
        <b>{{ preview.risk }}</b>
        <span>{{ preview.title }}</span>
        <span v-for="l in preview.payload?.lessons" :key="l.date + l.courseId + l.section">{{ l.date }} · {{ l.name }} · {{ l.section }} 节</span>
        <span v-if="preview.payload?.exams?.length">涉及考试，请单独核对缓考申请。</span>
        <small>预览有效至 {{ preview.expiresAt?.replace('T',' ') }}</small>
        <CourseChangeComparison :payload="preview.payload" />
        <div class="preview-row">
          <span class="preview-label">审批链</span>
          <span>
            <el-tag v-for="(a, i) in (preview.approvers || [])" :key="i" size="small" effect="plain"
                    style="margin-right:6px">{{ a.role }} · {{ a.name }}</el-tag>
          </span>
        </div>
        <div class="preview-row"><span class="preview-label">影响</span><span>{{ preview.impact }}</span></div>
        <div class="preview-row"><span class="preview-label">规则</span><span class="preview-policy">{{ preview.policy }}</span></div>
      </div>
      <el-alert v-else-if="previewError" :title="previewError" type="warning" :closable="false" show-icon>
        <el-button link @click="retryPreview">重新读取</el-button>
      </el-alert>

      <div class="form-note">提交后进入审批，审批通过前不会生效；你可以在「我的申请」查看进度。</div>
    </el-form>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" :disabled="!canSubmit" @click="submit">
        提交申请
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { approvalApi, courseApi, selectionApi } from '../../api'
import { useSelfStudent } from '../../composables/useSelf'
import { CURRENT_SEMESTER } from '../../utils/semester'
import CourseChangeComparison from './CourseChangeComparison.vue'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  type: { type: String, default: 'COURSE_DROP' },
  course: { type: Object, default: null },
  keyword: { type: String, default: '' },
  dates: Array,
  exam: Object,
  initialReason: { type: String, default: '' }
})
const emit = defineEmits(['update:modelValue', 'success'])

const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const title = computed(() => ({
  COURSE_DROP: '退课申请',
  COURSE_ADD: '补选申请',
  DEFER: '缓考申请',
  LEAVE: '请假申请'
}[props.type] || '教务申请'))

const reason = ref('')
const courseId = ref(null)
const range = ref([])
const material = ref(false)
const dropOptions = ref([])
const preview = ref(null)
const previewError = ref('')
const previewLoading = ref(false)
const submitting = ref(false)
const aiLoading = ref(false)
const suggestedReason = ref('')
let insertedReason = null
let reasonVersion = 0
const loadingCourses = ref(false)
let previewVersion = 0
let openVersion = 0
const student = ref(null)
const { load: loadSelf } = useSelfStudent()

const days = computed(() => {
  if (!range.value || range.value.length !== 2) return 0
  const a = new Date(range.value[0])
  const b = new Date(range.value[1])
  return Math.floor((b - a) / 86400000) + 1
})

// ---- AI 生成申请理由（任务#11） ----
const REASON_TYPE = { COURSE_DROP: 'WITHDRAW', LEAVE: 'LEAVE', COURSE_ADD: 'SUPPLEMENT' }

function selectedCourse() {
  if (props.type === 'COURSE_ADD') return props.course || null
  return dropOptions.value.find((c) => c.id === courseId.value) || props.course || null
}

/** 把当前申请类型 + 课程/时间拼成给模型的上下文 */
function buildReasonContext() {
  if (props.type === 'LEAVE') {
    const [start, end] = range.value || []
    return start && end
      ? `请假时间：${start} 至 ${end}，共 ${days.value} 天`
      : '请假申请，时间待确认'
  }
  const course = selectedCourse()
  const action = props.type === 'COURSE_ADD' ? '补选' : '退课'
  if (!course?.name) return `${action}申请`
  const time = course.scheduleTime ? `，上课时间 ${course.scheduleTime}` : ''
  return `${action}课程《${course.name}》${time}`
}

async function generateReason() {
  if (aiLoading.value) return
  const type = REASON_TYPE[props.type]
  if (!type) return
  if ((props.type === 'COURSE_DROP' || props.type === 'COURSE_ADD') && !selectedCourse()?.name) {
    ElMessage.warning('请先选择课程，AI 才能写出更贴切的理由')
    return
  }
  if (props.type === 'LEAVE' && days.value <= 0) {
    ElMessage.warning('请先选择请假时间，AI 才能写出更贴切的理由')
    return
  }
  const version = ++reasonVersion
  const original = reason.value
  suggestedReason.value = ''
  aiLoading.value = true
  try {
    const data = await approvalApi.generateReason({
      type,
      context: buildReasonContext(),
      extra: original.trim()
    })
    if (version !== reasonVersion || !visible.value || submitting.value) return
    if (data?.reason) {
      const draft = String(data.reason).slice(0, 200)
      if (!original.trim() && reason.value === original) {
        reason.value = draft
        insertedReason = draft
        ElMessage.success('已填入申请理由，可继续修改')
      } else {
        suggestedReason.value = draft
      }
    } else {
      ElMessage.warning('AI 没有返回理由，请手动填写')
    }
  } catch (e) {
    // 429 由后端限流返回，提示后不阻塞表单；其余错误已由拦截器统一提示
    if (e?.response?.status === 429) ElMessage.warning('请求过于频繁，请稍后再试')
  } finally {
    if (version === reasonVersion) aiLoading.value = false
  }
}

function adoptDraft() {
  reason.value = suggestedReason.value
  insertedReason = reason.value
  suggestedReason.value = ''
}

watch([visible, () => props.type, () => props.course?.id, courseId, () => range.value?.join('/')], () => {
  reasonVersion++
  if (insertedReason !== null && reason.value === insertedReason) reason.value = ''
  insertedReason = null
  suggestedReason.value = ''
  aiLoading.value = false
}, { flush: 'sync' })

const canSubmit = computed(() => {
  if (!reason.value.trim() || !preview.value || previewError.value || previewLoading.value || submitting.value) return false
  if (props.type === 'COURSE_DROP' || props.type === 'COURSE_ADD') return !!courseId.value
  if (props.type === 'DEFER') return material.value && !!props.exam
  if (props.type === 'LEAVE') return days.value > 0
  return false
})

let delay
watch(reason, () => {
  clearTimeout(delay)
  if (!visible.value || submitting.value) return
  previewVersion++
  preview.value = null
  delay = setTimeout(loadPreview, 300)
}, { flush: 'sync' })

watch(() => props.modelValue, (v) => { if (!v) reset() })

async function onOpen() {
  const version = ++openVersion
  reason.value = props.initialReason || ''
  range.value = props.dates ? [...props.dates] : []
  material.value = false
  preview.value = null
  previewError.value = ''
  courseId.value = props.course?.id || null
  if (props.type === 'COURSE_DROP') {
    await loadDropOptions(version)
    if (version !== openVersion || previewError.value) return
    if (courseId.value && !dropOptions.value.some((c) => c.id === courseId.value)) {
      courseId.value = null
      previewError.value = '该课程已出成绩或不可退，不能提交退课申请'
    }
    if (!courseId.value && props.keyword) {
      const hits = dropOptions.value.filter((c) => c.name.includes(props.keyword))
      if (hits.length === 1) courseId.value = hits[0].id
    }
  }
  if (props.type === 'COURSE_ADD') {
    courseId.value = props.course?.id || null
  }
  if (courseId.value || props.exam || (props.type === 'LEAVE' && days.value)) await loadPreview()
}

async function loadDropOptions(version) {
  loadingCourses.value = true
  try {
    student.value = await loadSelf()
    if (!student.value) {
      dropOptions.value = []
      return
    }
    const [list, all] = await Promise.all([
      selectionApi.list(student.value.id),
      courseApi.list()
    ])
    const map = new Map((all || []).map((c) => [c.id, c]))
    if (version !== openVersion) return
    dropOptions.value = (list || [])
      .filter((s) => s.status === 1 && s.score == null)
      .map((s) => map.get(s.courseId))
      .filter(c => c?.semester === CURRENT_SEMESTER)
  } catch {
    if (version === openVersion) previewError.value = '可退课程读取失败'
  } finally {
    if (version === openVersion) loadingCourses.value = false
  }
}

function retryPreview() {
  if (props.type === 'COURSE_DROP' && !dropOptions.value.length) return onOpen()
  return loadPreview()
}

async function loadPreview() {
  clearTimeout(delay)
  const version = ++previewVersion
  previewLoading.value = false
  preview.value = null
  previewError.value = ''
  if (props.type === 'COURSE_DROP' || props.type === 'COURSE_ADD') {
    if (!courseId.value) return
  }
  if (props.type === 'LEAVE' && days.value <= 0) return
  previewLoading.value = true
  try {
    const body = {
      type: props.type,
      examId: props.exam?.id,
      courseId: courseId.value || props.course?.id,
      courseName: props.course?.name,
      startDate: props.type === 'LEAVE' ? range.value[0] : undefined,
      endDate: props.type === 'LEAVE' ? range.value[1] : undefined,
      reason: reason.value.trim() || '（待填写）'
    }
    const next = await approvalApi.preview(body)
    if (version === previewVersion) preview.value = next
  } catch (e) {
    if (version === previewVersion) previewError.value = e?.response?.data?.message || e?.message || '暂时无法计算审批链'
  } finally {
    if (version === previewVersion) previewLoading.value = false
  }
}

async function submit() {
  if (submitting.value || !canSubmit.value) return
  // 先同步置位：确认框弹出前就锁住，双击不会开两个确认框、更不会双提交
  submitting.value = true
  const approvers = (preview.value?.approvers || [])
    .map((a) => `${a.role} ${a.name}`).join(' → ') || '系统按规则解析'
  const summary = `确认提交「${preview.value.title}」？\n审批链：${approvers}\n原因：${reason.value.trim()}`
  try {
    await ElMessageBox.confirm(summary, '确认提交', {
      confirmButtonText: '确认提交',
      cancelButtonText: '再改改',
      type: 'warning'
    })
  } catch {
    submitting.value = false
    return
  }
  try {
    const body = {
      type: props.type,
      examId: props.exam?.id,
      courseId: courseId.value || props.course?.id,
      courseName: props.course?.name,
      startDate: props.type === 'LEAVE' ? range.value[0] : undefined,
      endDate: props.type === 'LEAVE' ? range.value[1] : undefined,
      reason: reason.value.trim()
    }
    body.previewId = preview.value.previewId
    body.idempotencyKey = body.previewId
    body.materialConfirmed = material.value
    const view = await approvalApi.submit(body)
    ElMessage.success('已提交：' + view.requestNo)
    emit('success', view)
    visible.value = false
  } catch (e) {
    if (e.response) previewError.value = e.response.data?.message || e.message
  } finally {
    submitting.value = false
  }
}

function reset() {
  clearTimeout(delay)
  openVersion++
  previewVersion++
  previewLoading.value = false
  loadingCourses.value = false
  aiLoading.value = false
  dropOptions.value = []
  reason.value = ''
  range.value = []
  preview.value = null
  previewError.value = ''
  courseId.value = null
}

function disablePast(date) {
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  return date.getTime() < today.getTime()
}
</script>

<style scoped>
.approval-form { margin-top: 4px; }
.preview-box { overflow-wrap: anywhere; }
@media (max-width: 520px) {
  .approval-form { max-height: calc(88dvh - 150px); overflow-y: auto; padding-inline: 4px; }
  .approval-form :deep(.el-form-item) { display: block; }
  .approval-form :deep(.el-form-item__label) { justify-content: flex-start; }
  .approval-form :deep(.el-checkbox__label) { white-space: normal; }
}
.fixed-course { display: flex; flex-direction: column; gap: 3px; color: var(--sc-text); }
.fixed-course span { font-size: 11px; color: var(--sc-muted); }
.form-hint { font-size: 11px; color: var(--sc-faint); margin-top: 4px; }
.reason-bar { display: flex; align-items: center; justify-content: space-between; gap: 8px; width: 100%; margin-bottom: 4px; }
.reason-tip { font-size: 11px; color: var(--sc-faint); line-height: 1.5; }
.reason-draft { width: 100%; padding: 12px; margin-top: 8px; border-left: 3px solid var(--sc-primary); background: var(--sc-surface-2); }
.reason-draft p { margin: 4px 0 10px; white-space: pre-wrap; line-height: 1.6; }
.preview-box { background: var(--sc-surface-2); border: 1px solid var(--sc-border); border-radius: 2px;
  padding: 10px 12px; margin: 4px 0 10px; display: flex; flex-direction: column; gap: 7px; }
.preview-row { display: flex; gap: 10px; font-size: 12.5px; color: var(--sc-regular); line-height: 1.6; }
.preview-label { width: 52px; flex-shrink: 0; color: var(--sc-faint); }
.preview-policy { color: var(--sc-accent); }
.form-note { font-size: 11px; color: var(--sc-faint); margin-top: 8px; line-height: 1.6; }
</style>
