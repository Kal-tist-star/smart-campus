<template>
  <div class="dep-map" :class="{ compact }" tabindex="0" aria-label="课程依赖地图。按学期从左到右排列，点击课程节点查看先修、后继与修读记录。方向键在节点间移动。">
    <div ref="wrap" class="dep-inner">
    <div class="dep-columns">
      <section v-for="col in columns" :key="col.term" class="dep-col" :aria-label="col.label">
        <h4 class="dep-term">{{ col.label }}</h4>
        <button v-for="n in col.nodes" :key="n.code" :ref="el => setRef(n.code, el)" type="button"
                class="dep-node" :class="['st-' + statusClass(n.status), { required: n.required, selected: selected === n.code }]"
                :aria-pressed="selected === n.code" :data-code="n.code"
                :title="`${n.name} · ${statusLabel(n.status)}${n.prerequisites.length ? ' · 先修：' + names(n.prerequisites) : ''}`"
                @click="$emit('select', n.code)" @keydown="onKey($event, n.code)">
          <span class="dep-name">{{ n.name }}</span>
          <span class="dep-meta">{{ n.credits }} 学分 · {{ statusLabel(n.status) }}</span>
          <span v-if="n.prerequisites.length || n.successors.length" class="dep-links">
            ← {{ n.prerequisites.length || '—' }} · {{ n.successors.length || '—' }} →
          </span>
        </button>
      </section>
    </div>
    <svg class="dep-edges" aria-hidden="true">
      <line v-for="(e, i) in edges" :key="i" :x1="e.x1" :y1="e.y1" :x2="e.x2" :y2="e.y2" :class="{ dimmed: selected && selected !== e.to && selected !== e.from }" />
    </svg>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = defineProps({ nodes: { type: Array, default: () => [] }, selected: { type: String, default: '' }, compact: { type: Boolean, default: false } })
defineEmits(['select'])

const wrap = ref(null)
const refs = new Map()
const edges = ref([])
const names = codes => (codes || []).map(c => props.nodes.find(n => n.code === c)?.name || c).join('、')

const columns = computed(() => {
  const byTerm = new Map()
  for (const n of props.nodes) {
    const term = n.term || '未安排学期'
    if (!byTerm.has(term)) byTerm.set(term, [])
    byTerm.get(term).push(n)
  }
  return [...byTerm.entries()].sort((a, b) => a[0].localeCompare(b[0])).map(([term, nodes]) => ({ term, label: term, nodes }))
})

function setRef(code, el) { if (el) refs.set(code, el); else refs.delete(code) }
function statusClass(s) { return String(s || '').toLowerCase() }
function statusLabel(s) {
  return { PASSED: '已通过', IN_PROGRESS: '在修', PENDING_RECOGNITION: '待认定', FAILED: '未通过', MISSING: '未修', UNVERIFIED: '待核实' }[s] || s
}

function draw() {
  const root = wrap.value
  if (!root || !root.getBoundingClientRect().width) return
  if (window.matchMedia('(max-width: 760px)').matches) { edges.value = []; return }
  const box = root.getBoundingClientRect()
  const list = []
  for (const n of props.nodes) for (const p of n.prerequisites || []) {
    const a = refs.get(p), b = refs.get(n.code)
    if (!a || !b) continue
    const ra = a.getBoundingClientRect(), rb = b.getBoundingClientRect()
    list.push({ from: p, to: n.code, x1: ra.right - box.left + 4, y1: ra.top + ra.height / 2 - box.top, x2: rb.left - box.left - 4, y2: rb.top + rb.height / 2 - box.top })
  }
  edges.value = list
}
let observer
onMounted(async () => { await nextTick(); draw(); observer = new ResizeObserver(draw); observer.observe(wrap.value); window.addEventListener('resize', draw) })
onBeforeUnmount(() => { observer?.disconnect(); window.removeEventListener('resize', draw) })
watch(() => [props.nodes, props.selected], async () => { await nextTick(); draw() }, { deep: true })

function onKey(e, code) {
  const order = props.nodes.map(n => n.code)
  const i = order.indexOf(code)
  let next = null
  if (e.key === 'ArrowRight' || e.key === 'ArrowDown') next = order[i + 1]
  else if (e.key === 'ArrowLeft' || e.key === 'ArrowUp') next = order[i - 1]
  else if (e.key === 'Home') next = order[0]
  else if (e.key === 'End') next = order[order.length - 1]
  if (next) { e.preventDefault(); refs.get(next)?.focus() }
}
</script>

<style scoped>
.dep-map { overflow-x: auto; padding-bottom: 4px; }
.dep-inner { position: relative; min-width: max-content; }
.dep-map:focus-visible { outline: 2px solid var(--sc-primary); outline-offset: 4px; }
.dep-columns { display: flex; gap: 40px; min-width: max-content; padding: 4px 8px 12px; position: relative; z-index: 1; }
.dep-col { display: flex; flex-direction: column; gap: 14px; min-width: 176px; }
.dep-term { margin: 0 0 2px; font: 600 13px var(--sc-font-sans); color: var(--sc-muted); letter-spacing: .04em; padding-bottom: 6px; border-bottom: 1px solid var(--sc-border); }
.dep-node { display: grid; gap: 3px; text-align: left; padding: 10px 12px; border: 1px solid var(--sc-border); border-left: 3px solid var(--sc-border-strong);
  background: var(--sc-surface); color: var(--sc-text); border-radius: var(--sc-radius-sm); cursor: pointer; font: inherit; transition: background .15s, border-color .15s; }
.dep-node:hover, .dep-node.selected { background: var(--sc-primary-soft); border-color: var(--sc-primary-3); }
.dep-node.required { border-left-color: var(--sc-primary); }
.dep-node.st-passed { border-left-color: var(--sc-success); }
.dep-node.st-in_progress { border-left-color: var(--sc-primary); }
.dep-node.st-pending_recognition { border-left-color: var(--sc-violet); }
.dep-node.st-failed, .dep-node.st-missing { border-left-color: var(--sc-danger); }
.dep-node.st-unverified { border-left-color: var(--sc-accent); border-style: dashed; }
.dep-name { font: 600 13.5px var(--sc-font-serif); }
.dep-meta { font-size: 11px; color: var(--sc-muted); }
.dep-links { font-size: 10.5px; color: var(--sc-faint); }
.dep-edges { position: absolute; inset: 0; width: 100%; height: 100%; pointer-events: none; z-index: 0; overflow: visible; }
.dep-edges line { stroke: var(--sc-primary-3); stroke-width: 1.2; }
.dep-edges line.dimmed { stroke: var(--sc-border); }
@media (max-width: 760px) { .dep-map { display: none; } }
</style>
