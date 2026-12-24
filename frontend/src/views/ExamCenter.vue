<template>
  <main class="sc-view exam-center">
    <header class="sc-page-head">
      <h1 class="sc-page-title">{{ admin ? '考务发布' : '考试与请假' }}</h1>
      <el-radio-group v-if="!admin" v-model="tab" aria-label="查看安排">
        <el-radio-button value="calendar">考试日历</el-radio-button>
        <el-radio-button value="leave">请假核对</el-radio-button>
      </el-radio-group>
    </header>
    <ImpactPanel v-if="!admin" :key="tab" :calendar="tab === 'calendar'" />
    <el-card v-else shadow="never">
      <h2>导入考试批次</h2>
      <p>按教学班导入 JSON 数组。时间使用北京时间，未定场需标记 unscheduled。截止时刻和材料渠道由教务员核定。</p>
      <input type="file" accept=".json" aria-label="导入考试名单" @change="importFile">
      <el-button text type="primary" @click="content = example">填入格式示例</el-button>
      <el-input type="textarea" v-model="content" :rows="10" aria-label="考试批次内容" placeholder="在这里粘贴考试批次与考生名单" />
      <p>
        <el-button type="primary" :loading="busy" @click="check(false)">核对名单与冲突</el-button>
        <el-button :disabled="!valid || busy" @click="check(true)">确认发布</el-button>
      </p>
      <p role="alert" v-if="error">{{ error }}</p>
      <section v-if="result" aria-live="polite">
        <p v-for="item in result.errors" :key="item" role="alert">{{ item }}</p>
        <article v-for="c in result.conflicts" :key="c.first + c.second" role="alert">
          <b>{{ c.first }} 与 {{ c.second }}</b>
          <p>重叠 {{ c.minutes }} 分钟 · {{ c.start.replace('T',' ') }} — {{ c.end.slice(11) }}</p>
          <div class="timeline" aria-label="考试时段">
            <span :style="band(c)"></span>
          </div>
          <div class="scale"><time>{{ c.earliest.slice(11,16) }}</time><b>重叠时段</b><time>{{ c.latest.slice(11,16) }}</time></div>
        </article>
        <p v-if="valid">名单和时间校验通过，等待教务员确认。</p>
        <p v-if="result.published">已发布。考生现在可以查询本人安排。</p>
      </section>
    </el-card>
  </main>
</template>

<script setup>
import { ref, computed, watch } from 'vue'
import { getRole, ROLE } from '../utils/auth'
import { examApi } from '../api'
import ImpactPanel from '../components/ai/ImpactPanel.vue'
const admin = getRole() === ROLE.ADMIN
const tab = ref('calendar')
const content = ref('')
const error = ref('')
const result = ref(null)
const busy = ref(false)
const valid = computed(() => result.value && !result.value.published && !result.value.conflicts.length && !result.value.errors.length)
const example = JSON.stringify([{ batch: '示例批次', kind: '期末', courseId: 1, campus: '东校区', room: '博学楼 101',
  startsAt: '2026-12-24T08:30:00', endsAt: '2026-12-24T10:00:00', students: ['示例学号'], deadline: null, channel: null }], null, 2)
watch(content, () => { result.value = null; error.value = '' }, { flush: 'sync' })
function band(c) {
  const first = Date.parse(c.earliest)
  const total = Date.parse(c.latest) - first
  return { marginLeft: (Date.parse(c.start) - first) * 100 / total + '%', width: (Date.parse(c.end) - Date.parse(c.start)) * 100 / total + '%' }
}
async function importFile(e) {
  const file = e.target.files[0]
  if (file) content.value = await file.text()
}
async function check(publish) {
  if (busy.value || (publish && !valid.value)) return
  const value = content.value
  busy.value = true
  error.value = ''
  result.value = null
  try {
    const next = await examApi.check(JSON.parse(value), publish)
    if (value === content.value) result.value = next
  } catch (e) {
    error.value = e.response?.data?.message || '请核对 JSON 格式与网络连接'
  } finally { busy.value = false }
}
</script>

<style scoped>
.exam-center { max-width: 960px; margin-inline: auto; }
h2 { font: 600 20px var(--sc-font-serif); }
p { line-height: 1.8; font-size: 14px; margin: 12px 0; }
[role=alert] { color: var(--sc-danger); }
.timeline { display: flex; background: var(--sc-primary-soft); height: 16px; }
.timeline span { background: var(--sc-danger); }
.scale { display: flex; justify-content: space-between; font-size: 12px; margin-top: 4px; }
input { max-width: 100%; margin-bottom: 10px; }
</style>
