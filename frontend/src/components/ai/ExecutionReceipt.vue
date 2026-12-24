<template>
  <aside v-if="payload" class="receipt">
    <p v-if="payload.examId">场次 #{{ payload.examId }} · {{ payload.examTime?.replace('T', ' ') }} · {{ payload.room }}</p>
    <p v-if="payload.materialConfirmed">申请人已声明交件，审批时请核实材料 · {{ payload.channel }}</p>
    <p v-if="payload.ruleVersion">适用规则 · {{ payload.ruleVersion }}</p>
    <p v-if="payload.executionIssue" role="alert">{{ payload.executionIssue }}</p>
    <p v-if="payload.effect"><b>{{ payload.effect }}</b> · {{ payload.executedAt?.replace('T', ' ').slice(0,19) }}</p>
    <p v-if="payload.selectedAfter != null">已选人数 {{ payload.selectedBefore }} → {{ payload.selectedAfter }}</p>
    <p v-for="item in payload.review" :key="item">已有考勤，需教师核对 · {{ item }}</p>
    <details v-if="payload.lessons?.length">
      <summary>涉及 {{ payload.lessons.length }} 次课</summary>
      <p v-for="l in payload.lessons" :key="l.date + l.courseId + l.section">{{ l.date }} · {{ l.name }} · {{ l.section }} 节</p>
    </details>
  </aside>
</template>
<script setup>
defineProps({ payload: Object })
</script>
<style scoped>
.receipt { font-size: 13px; line-height: 1.65; color: var(--sc-regular); }
p { margin: 6px 0; }
b { color: var(--sc-success); }
summary { color: var(--sc-primary); cursor: pointer; }
</style>
