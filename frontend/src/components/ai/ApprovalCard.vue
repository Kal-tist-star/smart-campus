<template>
  <div v-if="isDraft" class="approval-card draft">
    <div class="ac-head">
      <span class="ac-kicker">申请预览</span>
      <el-tag size="small" type="warning" effect="plain">待提交</el-tag>
    </div>
    <div class="ac-title">{{ card.title }}</div>
    <CourseChangeComparison :payload="card.payload" />
    <div class="ac-row"><span class="ac-label">原因</span><span>{{ card.reason }}</span></div>
    <div class="ac-row"><span class="ac-label">影响</span><span>{{ card.impact }}</span></div>
    <div class="ac-row">
      <span class="ac-label">审批链</span>
      <span class="ac-approvers">
        <el-tag v-for="(a, i) in (card.approvers || [])" :key="i" size="small" effect="plain">
          {{ a.role }} · {{ a.name }}
        </el-tag>
      </span>
    </div>
    <div class="ac-policy">{{ card.policy }}</div>
    <div class="ac-actions">
      <el-button type="primary" size="small" :disabled="card.submitted" @click="$emit('submit', card)">
        {{ card.submitted ? '已提交' : '提交申请' }}
      </el-button>
      <el-button size="small" :disabled="card.submitted" @click="$emit('cancel', card)">取消</el-button>
    </div>
  </div>

  <div v-else-if="isStatus" class="approval-card status" :class="statusClass">
    <div class="ac-head">
      <span class="ac-kicker">申请状态 · {{ card.requestNo }}</span>
      <el-tag size="small" :type="statusTagType">{{ card.statusLabel || card.status }}</el-tag>
    </div>
    <div class="ac-title">{{ card.title }}</div>
    <div v-if="card.reason" class="ac-row"><span class="ac-label">原因</span><span>{{ card.reason }}</span></div>
    <ExecutionReceipt :payload="card.payload" />
        <CourseChangeComparison :payload="card.payload" :status="card.status" />
    <div v-if="card.currentApproverName" class="ac-row">
      <span class="ac-label">当前审批人</span><span>{{ card.currentApproverName }}</span>
    </div>
    <div v-if="card.decisionComment" class="ac-row">
      <span class="ac-label">审批意见</span><span>{{ card.decisionComment }}</span>
    </div>
    <div class="ac-actions" v-if="card.canCancel || card.status === 'REJECTED'">
      <el-button v-if="card.canCancel" size="small" @click="$emit('cancelRequest', card)">撤回申请</el-button>
      <el-button v-if="card.status === 'REJECTED'" type="primary" size="small"
                 @click="$emit('reapply', card)">修改原因重提</el-button>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import ExecutionReceipt from '../../components/ai/ExecutionReceipt.vue'
import CourseChangeComparison from './CourseChangeComparison.vue'

const props = defineProps({
  card: { type: Object, required: true }
})
defineEmits(['submit', 'cancel', 'cancelRequest', 'reapply'])

const isDraft = computed(() => props.card.cardType === 'approval_draft' && !props.card.dismissed)
const isStatus = computed(() => props.card.cardType === 'request_status')
const statusTagType = computed(() => ({
  PENDING: 'warning',
  APPROVED: 'success',
  REJECTED: 'danger',
  CANCELLED: 'info',
  EXPIRED: 'info',
  FAILED: 'danger'
}[props.card.status] || 'info'))
const statusClass = computed(() => `is-${(props.card.status || '').toLowerCase()}`)
</script>

<style scoped>
.approval-card { border: 1px solid var(--sc-border); border-radius: var(--sc-radius); padding: 12px 14px;
  background: var(--sc-surface); margin-top: 8px; max-width: 640px; }
.approval-card.draft { border-left: 3px solid var(--sc-accent); background: var(--sc-accent-soft); }
.approval-card.status { border-left: 3px solid var(--sc-primary); }
.approval-card.status.is-approved { border-left-color: var(--sc-success); background: var(--sc-success-soft); }
.approval-card.status.is-rejected { border-left-color: var(--sc-danger); background: var(--sc-danger-soft); }
.approval-card.status.is-cancelled { border-left-color: var(--sc-faint); background: var(--sc-surface-2); }
.ac-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 6px; }
.ac-kicker { font-size: 10px; color: var(--sc-faint); letter-spacing: .02em; }
.ac-title { font-family: var(--sc-font-serif); font-size: 14px; font-weight: 600; color: var(--sc-text); margin-bottom: 6px; }
.ac-row { display: flex; gap: 8px; font-size: 12.5px; color: var(--sc-regular); line-height: 1.7; }
.ac-label { color: var(--sc-faint); width: 64px; flex-shrink: 0; }
.ac-approvers { display: flex; flex-wrap: wrap; gap: 5px; }
.ac-policy { margin-top: 8px; font-size: 11px; color: var(--sc-accent); background: var(--sc-accent-soft);
  border-radius: 2px; padding: 6px 9px; line-height: 1.5; }
.ac-actions { display: flex; gap: 8px; margin-top: 10px; }
</style>
