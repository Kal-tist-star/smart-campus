<template>
  <el-dialog :model-value="modelValue" title="选课方案试算" width="min(640px, 94vw)"
             @update:model-value="$emit('update:modelValue', $event)">
    <h3>{{ course?.name }}</h3>
    <p>比较本学期同名教学班，最多调整一门已选课。名额按查询时计算，办理时仍需重新校验。</p>
    <div class="slot">
      <label>预留时间
        <select v-model="day">
          <option value="">不限</option>
          <option v-for="d in '一二三四五六日'" :key="d" :value="d">周{{ d }}</option>
        </select>
      </label>
      <label v-if="day">时段
        <select v-model="period">
          <option value="1-99">全天</option><option value="1-4">上午（1–4 节）</option>
          <option value="5-8">下午（5–8 节）</option><option value="9-99">晚上（9 节起）</option>
        </select>
      </label>
    </div>
    <div aria-live="polite" :aria-busy="loading">
      <p v-if="loading">正在核对教学班和已选课表…</p>
      <div v-else-if="error">试算未完成。<el-button link type="primary" @click="load">重新试算</el-button></div>
      <template v-else-if="result">
        <p v-if="!result.plans.length"><b>当前约束下没有可确认的方案。</b></p>
        <article v-for="plan in result.plans" :key="[plan.target.id, plan.remove?.id, plan.replacement?.id].join('-')">
          <header><strong>{{ title(plan) }}</strong>
            <span>{{ result.creditsBefore }} → {{ plan.creditsAfter }} 学分</span>
          </header>
          <div>目标班　{{ describe(plan.target) }} · {{ plan.targetNeedsApproval ? '满员，需申请补选' : '当前有余位' }}</div>
          <div v-if="plan.remove">先申请退课　{{ describe(plan.remove) }}</div>
          <div v-if="plan.replacement">换入班级　{{ describe(plan.replacement) }} · {{ plan.replacementNeedsApproval ? '满员，需申请补选' : '当前有余位' }}</div>
          <p v-if="plan.remove">退课须审批通过。后续班级的名额不会预留。</p>
          <el-button link type="primary" @click="$emit('locate', plan.remove || plan.target)">查看{{ plan.remove ? '需调整的教学班' : '目标教学班' }}</el-button>
        </article>
        <ul v-if="result.reasons.length"><li v-for="reason in result.reasons" :key="reason">{{ reason }}</li></ul>
      </template>
    </div>
  </el-dialog>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { selectionApi } from '../api'

const props = defineProps({ course: Object, modelValue: Boolean, initialDay: String, initialPeriod: String })
defineEmits(['update:modelValue', 'locate'])
const day = ref('')
const period = ref('5-8')
const slot = computed(() => day.value ? '周' + day.value + period.value + '节' : undefined)
const result = ref(null)
const loading = ref(false)
const error = ref(false)
let revision = 0

function describe(course) {
  return course.name + ' #' + course.id + ' · ' + (course.scheduleTime || '待排课')
}
function title(plan) {
  if (!plan.remove) return '保留全部已选课'
  if (plan.replacement || plan.target.name === plan.remove.name) return '调整一个教学班，保留原课程'
  return '退一门课，换入目标课程'
}
async function load() {
  const current = ++revision
  result.value = null
  error.value = false
  if (!props.modelValue || !props.course) return
  loading.value = true
  try {
    const data = await selectionApi.plan(props.course.id, slot.value)
    if (current === revision) result.value = data
  } catch {
    if (current === revision) error.value = true
  } finally {
    if (current === revision) loading.value = false
  }
}
watch(() => props.modelValue, open => {
  if (open) {
    day.value = props.initialDay || ''
    period.value = props.initialPeriod || '5-8'
  }
}, { immediate: true })
watch([() => props.modelValue, () => props.course?.id, slot], load, { immediate: true })
</script>

<style scoped>
h3 { margin: 0; color: var(--sc-text); }
p, li { color: var(--sc-muted); line-height: 1.6; }
.slot, header { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 16px; }
.slot { margin: 16px 0; }
select { border: 1px solid var(--sc-border); padding: 5px; background: var(--sc-surface); color: var(--sc-text); }
article { padding: 14px 0; border-top: 1px solid var(--sc-border); line-height: 1.8; }
header { justify-content: space-between; color: var(--sc-primary); margin-bottom: 4px; }
article p { margin: 4px 0; font-size: 12px; }
</style>
