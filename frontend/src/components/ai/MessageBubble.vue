<template>
  <div class="msg" :class="{ user: isUser }">
    <div class="avatar" :class="isUser ? 'user' : 'ai'">{{ isUser ? '我' : 'AI' }}</div>
    <div class="bubble-wrap">
      <div v-if="message.content" class="bubble" v-html="renderText(message.content)"></div>

      <div v-if="!isUser && message.model" class="model-tag">
        {{ message.provider === 'deepseek' ? '云端' : '本地' }} · {{ message.model }}
      </div>

      <div v-if="!isUser && message.content && !message.streaming && message.logId" class="rate-bar">
        <span class="rate-label">{{ message.rating == null ? '这个回答有帮助吗？' : '已评价，可切换' }}</span>
        <button type="button" class="rate-btn" :class="{ active: message.rating === 1 }"
                :disabled="ratingSaving != null" :aria-pressed="message.rating === 1"
                aria-label="有帮助" title="有帮助"
                @click="submitRate(1)">👍</button>
        <button type="button" class="rate-btn" :class="{ active: message.rating === 0 }"
                :disabled="ratingSaving != null" :aria-pressed="message.rating === 0"
                aria-label="没帮助" title="没帮助"
                @click="submitRate(0)">👎</button>
      </div>

      <div v-if="sources.length" class="sources">
        <el-collapse>
          <el-collapse-item :title="`参考资料（${sources.length} 条知识库命中）`" name="src">
            <div v-for="(s, j) in sources" :key="j" class="source-item">
              <el-tag size="small" type="info">相似度 {{ Number(s.score || 0).toFixed(2) }}</el-tag>
              <b>{{ s.title }}</b>
              <span class="src-src">{{ s.source }}</span>
              <p v-if="s.content" class="src-text">{{ s.content }}</p>
            </div>
          </el-collapse-item>
        </el-collapse>
      </div>

      <template v-for="(c, i) in cards" :key="i">
        <EventList v-if="c.cardType === 'campus_events'" embedded />
        <ImpactPanel v-else-if="c.cardType === 'leave_impact'" :key="c.eventId" :card="c" @success="$emit('success', $event)" />
        <el-alert v-else-if="c.cardType === 'risk'" :title="c.title + (c.eventId ? ' · 事件 #' + c.eventId : ' · 事件未保存')" type="warning" show-icon :closable="false" />
        <CourseChangeComparison v-else-if="c.cardType === 'course_change'" :payload="c.payload" />
        <ApprovalCard v-else-if="isApproval(c)" :card="c"
                      @submit="$emit('submit-draft', $event)"
                      @cancel="$emit('dismiss-draft', $event)"
                      @cancel-request="$emit('cancel-request', $event)"
                      @reapply="$emit('reapply', $event)" />
        <AcademicCard v-else-if="['graduation_progress','remedy_plan','general_elective'].includes(c.cardType)" :card="c" />
        <AcademicCard v-else-if="['graduation_progress','remedy_plan','general_elective'].includes(c.cardType)" :card="c" />
        <PagePreviewCard v-else-if="c.cardType === 'page_preview'" :card="c" @navigate="$emit('navigate', $event)" />
        <div v-else class="card-fallback">
          <b v-if="c.title">{{ c.title }}</b>
          <p v-if="c.content">{{ c.content }}</p>
          <p v-else-if="!c.title" class="card-fallback-hint">暂不支持展示的卡片类型：{{ c.cardType || '未知' }}</p>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import EventList from '../EventList.vue'
import ImpactPanel from './ImpactPanel.vue'
import ApprovalCard from './ApprovalCard.vue'
import CourseChangeComparison from './CourseChangeComparison.vue'
import PagePreviewCard from './PagePreviewCard.vue'
import AcademicCard from './AcademicCard.vue'
import { renderText } from '../../utils/markdown'
import { aiApi } from '../../api'

const props = defineProps({
  message: { type: Object, required: true }
})
defineEmits(['success', 'submit-draft', 'dismiss-draft', 'cancel-request', 'reapply', 'navigate'])

const isUser = computed(() => props.message.role === 'user')
const sources = computed(() => props.message.sources || [])
const cards = computed(() => (props.message.cards || []).filter((c) => c && (c.cardType || c.title || c.content)))

function isApproval(card) {
  return card.cardType === 'approval_draft' || card.cardType === 'request_status'
}

// ---- 满意度评价（任务#14） ----
const ratingSaving = ref(null) // 正在提交的 1/0，用于禁重复点击

async function submitRate(value) {
  const msg = props.message
  if (!msg.logId || ratingSaving.value != null) return
  if (msg.rating === value) return
  ratingSaving.value = value
  try {
    await aiApi.rate(msg.logId, value)
    msg.rating = value
    ElMessage.success(value === 1 ? '已记录：这个回答有帮助' : '已记录：这个回答没帮助')
  } catch (e) {
    if (e?.response?.status === 429) ElMessage.warning('请求过于频繁，请稍后再试')
    // 其余错误由 axios 拦截器统一提示
  } finally {
    ratingSaving.value = null
  }
}
</script>

<style scoped>
.msg { display: flex; margin-bottom: 16px; }
.msg.user { justify-content: flex-end; }
.avatar { width: 32px; height: 32px; border-radius: 50%; display: flex; align-items: center;
  justify-content: center; color: #fffdf8; flex-shrink: 0; font-size: 11px; font-weight: 600; }
.avatar.user { background: var(--sc-primary); }
.avatar.ai { background: var(--sc-success); }
.bubble-wrap:has(.impact) { width: 100%; }
.bubble-wrap { max-width: 80%; margin: 0 10px; min-width: 0; }
.bubble { padding: 10px 14px; border-radius: 2px; line-height: 1.8; font-size: 13.5px;
  word-break: break-word; }
.user .bubble { background: var(--sc-primary); color: #fffdf8; }
.ai .bubble { background: var(--sc-surface-2); border: 1px solid var(--sc-border); color: var(--sc-text); }
.bubble :deep(.md-table) { overflow-x: auto; margin: 6px 0; }
.bubble :deep(.md-table table) { border-collapse: collapse; font-size: 12.5px; background: var(--sc-surface); }
.bubble :deep(.md-table th),
.bubble :deep(.md-table td) { border: 1px solid var(--sc-border); padding: 5px 12px; text-align: left;
  white-space: nowrap; }
.bubble :deep(.md-table th) { background: var(--sc-surface-2); font-weight: 600; color: var(--sc-text); }
.bubble :deep(.md-table tbody tr:nth-child(even)) { background: var(--sc-surface-2); }
.bubble :deep(code) { background: var(--sc-surface-3); border-radius: 2px; padding: 1px 5px;
  font-family: Consolas, Monaco, monospace; font-size: 12px; }
.sources { margin-top: 6px; }
.model-tag { margin: 2px 0 4px; font-size: 11px; color: var(--sc-faint); }
.rate-bar { display: flex; align-items: center; gap: 6px; margin-top: 6px; }
.rate-label { color: var(--sc-faint); font-size: 11px; margin-right: 2px; }
.rate-btn { padding: 1px 7px; line-height: 18px; border: 1px solid var(--sc-border); border-radius: 12px;
  background: var(--sc-surface); color: var(--sc-muted); font-size: 12px; cursor: pointer;
  transition: all .15s; }
.rate-btn:hover:not(:disabled) { border-color: var(--sc-primary); color: var(--sc-primary); }
.rate-btn.active { border-color: var(--sc-primary); background: var(--sc-accent-soft); color: var(--sc-primary); }
.rate-btn:disabled { cursor: not-allowed; opacity: .45; }
.card-fallback { margin-top: 8px; padding: 10px 12px; border: 1px dashed var(--sc-border);
  border-radius: 2px; background: var(--sc-surface); font-size: 12.5px; color: var(--sc-regular); line-height: 1.7; }
.card-fallback b { display: block; color: var(--sc-text); margin-bottom: 4px; }
.card-fallback p { margin: 0; white-space: pre-wrap; }
.card-fallback-hint { color: var(--sc-faint); }
.source-item { border-bottom: 1px dashed var(--sc-border); padding: 6px 2px; font-size: 12.5px; }
.src-src { color: var(--sc-faint); font-size: 11px; margin-left: 8px; }
.src-text { color: var(--sc-muted); margin-top: 4px; max-height: 90px; overflow: hidden; }
@media (max-width: 900px) {
  .bubble-wrap:has(.impact) { width: 100%; }
.bubble-wrap { max-width: 88%; }
}
</style>
