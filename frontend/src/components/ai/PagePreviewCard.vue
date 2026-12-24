<template>
  <div class="page-preview-card">
    <div class="pp-head">
      <span class="pp-kicker">{{ card.kicker || '查询结果' }}</span>
      <span v-if="card.badge" class="pp-badge">{{ card.badge }}</span>
    </div>
    <div class="pp-title">{{ card.title }}</div>
    <div v-if="card.subtitle" class="pp-sub">{{ card.subtitle }}</div>

    <component :is="card.detailLabel ? 'details' : 'div'" v-if="items.length" class="pp-items">
      <summary v-if="card.detailLabel">{{ card.detailLabel }}</summary>
      <div v-for="(item, i) in items" :key="i" class="pp-item">
        <div class="pp-item-top">
          <span class="pp-item-title">{{ item.title }}</span>
          <span v-if="item.tag" class="pp-tag" :class="toneClass(item.tone)">{{ item.tag }}</span>
        </div>
        <div v-if="item.meta" class="pp-item-meta">{{ item.meta }}</div>
        <div v-if="item.note" class="pp-item-note">{{ item.note }}</div>
      </div>
    </component>
    <div v-else class="pp-empty">暂无符合条件的记录</div>

    <div v-if="actions.length" class="pp-actions">
      <el-button v-for="(a, i) in actions" :key="i" size="small"
                 :type="a.type || 'default'" @click="$emit('navigate', a)">
        {{ a.label }}
      </el-button>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  card: { type: Object, required: true }
})
defineEmits(['navigate'])

const items = computed(() => (Array.isArray(props.card.items) ? props.card.items : []))
const actions = computed(() => (Array.isArray(props.card.actions) ? props.card.actions : []))

function toneClass(tone) {
  return tone ? `tone-${tone}` : 'tone-info'
}
</script>

<style scoped>
.page-preview-card { border: 1px solid var(--sc-border); border-left: 3px solid var(--sc-primary);
  border-radius: var(--sc-radius); background: var(--sc-surface); margin-top: 8px;
  max-width: 640px; padding: 12px 14px; }
.pp-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pp-kicker { font-size: 10px; color: var(--sc-faint); letter-spacing: .06em; }
.pp-badge { font-size: 10px; color: var(--sc-muted); background: var(--sc-surface-2);
  border: 1px solid var(--sc-border); border-radius: 2px; padding: 1px 6px; }
.pp-title { font-family: var(--sc-font-serif); font-size: 15px; font-weight: 600;
  color: var(--sc-text); margin-top: 5px; line-height: 1.4; }
.pp-sub { font-size: 11px; color: var(--sc-muted); line-height: 1.7; margin-top: 4px; }
.pp-items { margin-top: 9px; }
.pp-items summary { cursor: pointer; color: var(--sc-primary); padding: 6px 0; }
.pp-item { padding: 8px 0; border-top: 1px dashed var(--sc-border); }
.pp-item:first-child { border-top: 1px solid var(--sc-border); }
.pp-item-top { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.pp-item-title { font-size: 13px; font-weight: 600; color: var(--sc-text); line-height: 1.5; }
.pp-tag { font-size: 10px; padding: 1px 6px; border-radius: 2px; white-space: nowrap;
  border: 1px solid transparent; }
.tone-success { color: var(--sc-success); background: var(--sc-success-soft); border-color: #c9d8c9; }
.tone-warning { color: var(--sc-warning); background: var(--sc-accent-soft); border-color: #e0c8b6; }
.tone-danger { color: var(--sc-danger); background: var(--sc-danger-soft); border-color: #e0c0bb; }
.tone-info, .tone-primary { color: var(--sc-primary); background: var(--sc-primary-soft); border-color: #c6d3e0; }
.pp-item-meta { font-size: 11px; color: var(--sc-muted); margin-top: 3px; line-height: 1.6; }
.pp-item-note { font-size: 10.5px; color: var(--sc-faint); margin-top: 2px; line-height: 1.6; }
.pp-empty { margin-top: 10px; padding: 8px 10px; font-size: 11.5px; color: var(--sc-faint);
  background: var(--sc-surface-2); border: 1px dashed var(--sc-border); }
.pp-actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 10px; }
@media (max-width: 900px) {
  .page-preview-card { max-width: none; padding: 11px 12px; }
  .pp-title { font-size: 14px; }
}
</style>
