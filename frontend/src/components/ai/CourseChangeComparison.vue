<template>
  <section v-if="payload?.creditsBefore != null" class="change-comparison" aria-label="退课影响对照">
    <strong>{{ payload.courseName }} · {{ payload.semester }}</strong>
    <div class="alternatives">
      <div><span>保留现状</span><b>{{ payload.creditsBefore }} 学分</b><small>{{ payload.scheduleTime || '未排课' }}</small></div>
      <div><span>若退课获批</span><b>{{ payload.creditsExpected }} 学分</b><small>移出该课程的排课</small></div>
    </div>
    <p v-if="payload.creditsAtApproval != null">审批时实际已选 {{ payload.creditsAtApproval }} 学分</p>
    <p v-else-if="status === 'APPROVED'">审批已通过，学分已按审批时口径处理（审批时的在册学分未单独留存）。</p>
    <p v-else-if="status === 'PENDING'">待审批，课程仍在课表中。</p>
    <p v-else-if="['REJECTED', 'CANCELLED', 'EXPIRED'].includes(status)">本次申请未改变选课记录。</p>
    <p v-else-if="status">该申请的学分变化以审批记录为准。</p>
  </section>
</template>

<script setup>
defineProps({ payload: Object, status: String })
</script>

<style scoped>
.change-comparison { padding: 12px; border: 1px solid var(--sc-border); background: var(--sc-surface); }
.change-comparison strong { font-size: 14px; }
.alternatives { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; margin-top: 8px; }
.alternatives div { display: grid; gap: 3px; border-top: 2px solid var(--sc-muted); padding: 6px 0; }
.alternatives div:last-child { border-color: var(--sc-primary); }
.alternatives span, .alternatives small, .change-comparison p { font-size: 12px; color: var(--sc-regular); }
.alternatives b { font-size: 20px; color: var(--sc-primary); }
</style>
