<template>
  <component :is="compact ? ElDrawer : 'aside'"
             v-bind="compact ? { modelValue: historyOpen, title: '历史对话', size: 'min(360px, 100vw)', direction: 'ltr', appendToBody: true } : {}"
             :class="compact ? 'history-drawer' : 'conv-sidebar'"
             @update:modelValue="historyOpen = $event">
    <div class="side-top">
      <div class="side-title">{{ compact ? '全部会话' : '对话' }}</div>
      <el-button type="primary" size="small" @click="startConversation">＋ 新对话</el-button>
    </div>
    <el-input v-model="keyword" size="small" placeholder="搜索对话" clearable class="side-search" />
    <div class="conv-list" v-loading="loading">
      <div v-for="c in filtered" :key="c.id" class="conv-item"
           :class="{ active: c.id === activeId }">
        <button class="conv-main" @click="select(c.id)">
          <div class="conv-title">{{ c.title || '新对话' }}</div>
          <div class="conv-time">{{ formatTime(c.lastMessageAt) }}</div>
        </button>
        <el-dropdown trigger="click" @command="(cmd) => onCommand(cmd, c)" @click.stop>
          <button class="conv-more" :aria-label="'管理对话 ' + (c.title || '新对话')" @click.stop>⋯</button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="rename">重命名</el-dropdown-item>
              <el-dropdown-item command="delete">删除</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
      <el-empty v-if="!loading && filtered.length === 0" description="暂无对话" :image-size="64" />
    </div>
  </component>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { ElDrawer, ElMessageBox } from 'element-plus'

const props = defineProps({
  conversations: { type: Array, default: () => [] },
  activeId: { type: Number, default: null },
  loading: { type: Boolean, default: false }
})
const emit = defineEmits(['new', 'select', 'rename', 'delete'])
const keyword = ref('')
const media = window.matchMedia('(max-width: 900px)')
const compact = ref(media.matches)
const historyOpen = ref(false)
function syncWidth() {
  compact.value = media.matches
  if (!compact.value) historyOpen.value = false
}
onMounted(() => media.addEventListener('change', syncWidth))
onBeforeUnmount(() => media.removeEventListener('change', syncWidth))
function openHistory() { historyOpen.value = true }
defineExpose({ openHistory })
function select(id) {
  historyOpen.value = false
  emit('select', id)
}
function startConversation() {
  historyOpen.value = false
  emit('new')
}

const filtered = computed(() => {
  const k = keyword.value.trim()
  if (!k) return props.conversations
  return props.conversations.filter((c) => (c.title || '').includes(k))
})

function formatTime(t) {
  if (!t) return ''
  const d = new Date(t)
  const now = new Date()
  const sameDay = d.toDateString() === now.toDateString()
  if (sameDay) return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  return `${d.getMonth() + 1}-${String(d.getDate()).padStart(2, '0')}`
}

async function onCommand(cmd, c) {
  if (cmd === 'rename') {
    try {
      const { value } = await ElMessageBox.prompt('输入新的对话标题', '重命名', {
        inputValue: c.title || '',
        confirmButtonText: '保存',
        cancelButtonText: '取消'
      })
      if (value && value.trim()) emit('rename', c.id, value.trim())
    } catch { /* 取消 */ }
  } else if (cmd === 'delete') {
    try {
      await ElMessageBox.confirm('删除后该对话记录不可恢复，确定删除？', '删除对话', {
        confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning'
      })
      emit('delete', c.id)
    } catch { /* 取消 */ }
  }
}
</script>

<style scoped>
.conv-sidebar { width: clamp(192px, 17vw, 244px); flex-shrink: 0; display: flex; flex-direction: column;
  border-right: 1px solid var(--sc-border); background: var(--sc-surface-2); }
.side-top { display: flex; align-items: center; justify-content: space-between; padding: 16px 14px 10px; }
.side-title { font-family: var(--sc-font-serif); font-size: 15px; font-weight: 600; color: var(--sc-text); }
.side-search { padding: 0 12px 10px; }
.conv-list { flex: 1; overflow-y: auto; padding: 2px 8px 10px; }
.conv-item { display: flex; align-items: center; gap: 6px; padding: 10px 10px; border-radius: var(--sc-radius-sm);
  cursor: pointer; transition: background .15s; border-left: 2px solid transparent; }
.conv-item:hover { background: var(--sc-surface); }
.conv-item.active { background: var(--sc-surface); border-left-color: var(--sc-primary); }
.conv-main { flex: 1; min-width: 0; border: 0; background: none; color: inherit; text-align: left; font: inherit; padding: 3px 0; cursor: pointer; }
.conv-title { font-size: 12.5px; color: var(--sc-text); white-space: nowrap; overflow: hidden;
  text-overflow: ellipsis; }
.conv-time { font-size: 12px; color: var(--sc-faint); margin-top: 3px; }
.conv-more { color: var(--sc-muted); border: 0; background: none; font-size: 18px; line-height: 1; min-width: 32px; min-height: 32px; padding: 2px 4px; border-radius: var(--sc-radius-sm); }
.conv-more:hover { background: var(--sc-surface-3); color: var(--sc-primary); }
@media (max-width: 900px) {
  .conv-item { min-height: 46px; }
}
</style>
