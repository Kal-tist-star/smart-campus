<template>
  <div class="academic-card" :class="card.cardType">
    <div class="ac-head">
      <span class="ac-kicker">{{ card.kicker || '教务核对' }}<template v-if="card.eventId"> · 事件 #{{ card.eventId }}</template></span>
      <span class="ac-badge">服务端计算 · 本地</span>
    </div>
    <template v-if="card.cardType === 'graduation_progress'">
      <template v-if="data.planStatus === 'OK'">
        <div class="ac-nums">
          <span v-for="s in rows" :key="s.label"><b>{{ s.value }}</b>{{ s.label }}</span>
        </div>
        <p class="ac-line" v-if="requiredGaps.length">指定必修 {{ requiredGaps.length }} 门
          <span v-for="g in requiredGaps" :key="g.code" class="ac-chip" :class="'t-' + tone(g.status)">
            {{ g.name }} · {{ gapLabels[g.status] || '待核实' }}
          </span>
        </p>
        <p class="ac-line" v-else>指定必修暂无缺口，课程组学分请查看完整页面。</p>
      </template>
      <p v-else class="ac-warn">{{ data.issues?.[0] || '未能匹配培养方案' }}</p>
    </template>
    <template v-else-if="card.cardType === 'remedy_plan'">
      <p class="ac-line" v-if="data.rule">适用 {{ data.rule.audience }}：可登记重修 {{ data.retakeCount }} 门<template v-if="data.overQuota.length">，{{ data.overQuota.length }} 门超出上限</template>；补修 {{ data.makeupCount }} 门另算</p>
      <p class="ac-line ac-warn" v-else>{{ data.issues?.[0] }}</p>
      <ul class="ac-list">
        <li v-for="it in data.items.filter(i => !['MANUAL'].includes(i.route)).slice(0, 6)" :key="it.code">
          <b>{{ it.name }}</b><span :class="'t-' + it.tone">{{ it.advice }}</span></li>
      </ul>
    </template>
    <template v-else>
      <div class="ac-nums">
        <span><b>{{ num(data.numbers.earned) }}</b>已获</span>
        <span><b>{{ num(data.numbers.inProgress) }}</b>在修</span>
        <span v-if="data.numbers.stageRequired != null"><b>{{ num(data.numbers.stageShortfall) }}</b>阶段尚缺</span>
        <span v-if="data.numbers.totalRequired != null"><b>{{ num(data.numbers.totalShortfall) }}</b>总要求尚缺</span>
      </div>
      <p class="ac-line" v-if="data.routes.length">可办理：<span v-for="r in data.routes" :key="[r.kind,r.windowId,r.cancelledCourseId].join('-')" class="ac-chip">{{ r.label }} {{ r.originalName }}</span></p>
      <p class="ac-line ac-warn" v-else>当前没有已核实的补选路径，请联系教务处。</p>
    </template>
    <div class="ac-actions">
      <el-button size="small" type="primary" plain @click="go">查看完整页面与依据</el-button>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRouter } from 'vue-router'

const props = defineProps({ card: { type: Object, required: true } })
const router = useRouter()
const data = computed(() => props.card.data || {})
const requiredGaps = computed(() => (data.value.gaps || []).filter(g => g.required))
const gapLabels = { MISSING: '未修', FAILED: '未通过', UNVERIFIED: '待核实', PENDING_RECOGNITION: '待认定' }
const num = v => v == null ? '—' : Number(v)
const tone = s => ({ PASSED: 'success', IN_PROGRESS: 'primary', PENDING_RECOGNITION: 'warning', FAILED: 'danger', MISSING: 'danger', UNVERIFIED: 'info' })[s] || 'info'
const rows = computed(() => data.value.summary ? [
  { label: '已获', value: num(data.value.summary.earned) }, { label: '在修', value: num(data.value.summary.inProgress) },
  { label: '待认定', value: num(data.value.summary.pendingRecognition) }, { label: '剩余', value: num(data.value.summary.remaining) }
] : [])
const tabs = { graduation_progress: 'progress', remedy_plan: 'remedy', general_elective: 'general' }
function go() {
  router.push({ path: '/academic', query: { tab: tabs[props.card.cardType] || 'progress' } })
}
</script>

<style scoped>
.academic-card { border: 1px solid var(--sc-border); border-left: 3px solid var(--sc-primary); border-radius: var(--sc-radius);
  background: var(--sc-surface); margin-top: 8px; padding: 12px 14px; max-width: 640px; }
.ac-head { display: flex; justify-content: space-between; gap: 8px; font-size: 10.5px; color: var(--sc-faint); letter-spacing: .04em; }
.ac-badge { border: 1px solid var(--sc-border); border-radius: 2px; padding: 1px 6px; }
.ac-nums { display: flex; gap: 18px; flex-wrap: wrap; margin: 10px 0 6px; }
.ac-nums span { display: grid; font-size: 11px; color: var(--sc-muted); }
.ac-nums b { font: 600 22px var(--sc-font-serif); color: var(--sc-primary); }
.ac-line { margin: 6px 0 0; font-size: 12.5px; line-height: 1.7; color: var(--sc-regular); }
.ac-warn { color: var(--sc-warning); }
.ac-chip { display: inline-block; border: 1px solid var(--sc-border); border-radius: 2px; padding: 0 6px; margin: 2px 4px 2px 0; font-size: 11.5px; background: var(--sc-surface-2); }
.ac-chip.t-danger { border-color: #e0c0bb; color: var(--sc-danger); background: var(--sc-danger-soft); }
.ac-chip.t-warning { border-color: #e0c8b6; color: var(--sc-warning); background: var(--sc-accent-soft); }
.ac-chip.t-info { border-color: var(--sc-border); color: var(--sc-muted); }
.ac-list { list-style: none; margin: 6px 0 0; padding: 0; }
.ac-list li { display: grid; gap: 1px; padding: 6px 0; border-top: 1px dashed var(--sc-border); font-size: 12.5px; }
.ac-list b { font-family: var(--sc-font-serif); }
.ac-list .t-danger { color: var(--sc-danger); } .ac-list .t-warning { color: var(--sc-warning); } .ac-list .t-success { color: var(--sc-success); } .ac-list .t-info { color: var(--sc-primary); }
.ac-actions { margin-top: 10px; }
@media (max-width: 900px) { .academic-card { max-width: none; } }
</style>
