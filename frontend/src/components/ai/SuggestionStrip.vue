<template>
  <div v-if="suggestions.length" class="suggestion-strip">
    <div class="sug-head">下一步，你可以试试</div>
    <div class="sug-grid">
      <button v-for="s in suggestions" :key="s.title" class="sug-card" @click="$emit('pick', s.prompt)">
        <span class="sug-type">{{ typeText(s.type) }}</span>
        <span class="sug-title">{{ s.title }}</span>
        <span class="sug-desc">{{ s.desc }}</span>
        <span class="sug-go">问助手 →</span>
      </button>
    </div>
  </div>
</template>

<script setup>
defineProps({
  suggestions: { type: Array, default: () => [] }
})
defineEmits(['pick'])

function typeText(type) {
  return { approval: '审批', course: '选课', score: '成绩', notice: '公告' }[type] || '建议'
}
</script>

<style scoped>
.suggestion-strip { padding: 14px 18px 4px; }
.sug-head { font-size: 11px; color: var(--sc-faint); letter-spacing: .04em; margin-bottom: 8px; }
.sug-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; }
.sug-card { text-align: left; border: 1px solid var(--sc-border); background: var(--sc-surface); border-radius: var(--sc-radius);
  padding: 12px 14px; cursor: pointer; display: flex; flex-direction: column; gap: 4px;
  transition: border-color .15s, background .15s; }
.sug-card:hover { border-color: var(--sc-primary-3); background: var(--sc-surface-2); }
.sug-type { font-size: 10px; color: var(--sc-accent); font-weight: 600; }
.sug-title { font-family: var(--sc-font-serif); font-size: 14px; color: var(--sc-text); font-weight: 600; }
.sug-desc { font-size: 11px; color: var(--sc-muted); line-height: 1.5; }
.sug-go { font-size: 10.5px; color: var(--sc-primary); margin-top: 2px; }
@media (max-width: 900px) {
  .sug-grid { grid-template-columns: 1fr; }
}
</style>
