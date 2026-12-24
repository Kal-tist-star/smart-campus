<template>
  <div class="sc-view">
    <div class="sc-page-head">
      <div>
        <h1 class="sc-page-title">AI 统计与日志</h1>
        <p class="sc-page-sub">本地模型与云端模型的调用对比、问答记录与 token 消耗</p>
      </div>
    </div>

    <div class="rate-cards" v-loading="loadingRating">
      <div class="rate-card">
        <span class="rc-label">评价总数</span>
        <b class="rc-value">{{ rating.total ?? 0 }}</b>
        <span class="rc-hint">累计收到的好/差评</span>
      </div>
      <div class="rate-card">
        <span class="rc-label">好评率</span>
        <b class="rc-value">{{ goodRatePercent == null ? '—' : goodRatePercent + '%' }}</b>
        <el-progress v-if="goodRatePercent != null" :percentage="goodRatePercent" :stroke-width="8" :show-text="false" class="rc-bar" />
      </div>
      <div class="rate-card">
        <span class="rc-label">差评数</span>
        <b class="rc-value danger">{{ rating.bad ?? 0 }}</b>
        <span class="rc-hint">好评 {{ rating.good ?? 0 }} 条</span>
      </div>
    </div>

    <el-card shadow="never" header="服务商对比统计(本地 vs 云端)" class="stats-card">
      <el-table :data="modelStats" v-loading="loadingStats" border>
        <el-table-column prop="provider" label="服务商" width="154">
          <template #default="{ row }">
            <el-tag :type="row.provider === 'deepseek' ? 'danger' : 'success'">
              {{ providerLabel(row.provider) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="model" label="模型" width="140" />
        <el-table-column prop="count" label="问答次数" width="110" />
        <el-table-column label="平均耗时" width="150">
          <template #default="{ row }">
            {{ row.count ? (row.avgDurationMs / 1000).toFixed(1) + ' s' : '-' }}
          </template>
        </el-table-column>
        <el-table-column prop="totalTokens" label="总 token" width="120" />
        <el-table-column prop="avgTotalTokens" label="平均 token/次" />
        <el-table-column min-width="1" />
      </el-table>
      <p v-for="row in nonModelStats" :key="row.provider + row.model" class="system-count">{{ providerLabel(row.provider) }} {{ row.count }} 次，单独计数。</p>
    </el-card>

    <el-card shadow="never" header="AI 问答日志">
      <el-input v-model="eventId" clearable aria-label="审计事件号" placeholder="按事件号核对" style="max-width:280px;margin-bottom:12px" @keyup.enter="loadLogs" @clear="loadLogs">
        <template #append><el-button @click="loadLogs">查看事件</el-button></template>
      </el-input>
      <el-table :data="logs" v-loading="loadingLogs" size="small" max-height="460">
        <el-table-column prop="id" label="ID" width="60" />
        <el-table-column prop="username" label="提问人" width="90" />
        <el-table-column label="来源" width="125">
          <template #default="{ row }">{{ providerLabel(row.provider) }}</template>
        </el-table-column>
        <el-table-column prop="question" label="问题" min-width="180" show-overflow-tooltip />
        <el-table-column prop="answer" label="回答" min-width="200" show-overflow-tooltip />
        <el-table-column prop="toolUsed" label="工具" width="100" />
        <el-table-column label="耗时" width="80">
          <template #default="{ row }">{{ (row.durationMs / 1000).toFixed(1) }}s</template>
        </el-table-column>
        <el-table-column label="token" width="110">
          <template #default="{ row }">{{ row.promptTokens }}+{{ row.completionTokens }}</template>
        </el-table-column>
        <el-table-column label="时间" width="150">
          <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
        </el-table-column>
        <el-table-column min-width="1" />
      </el-table>
      <div style="margin-top:10px;display:flex;justify-content:flex-end">
        <el-button size="small" @click="loadLogs">刷新日志</el-button>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { aiApi } from '../../api'
import { formatDateTime } from '../../utils/format'

const stats = ref([])
const logs = ref([])
const eventId = ref('')
const loadingStats = ref(false)
const loadingLogs = ref(false)
const rating = ref({})
const loadingRating = ref(false)

// system 审批执行与 local 教务记录查询均由业务代码直接处理。
const isModelCall = row => row.provider !== 'system' && row.provider !== 'local'
const modelStats = computed(() => stats.value.filter(isModelCall))
const nonModelStats = computed(() => stats.value.filter(row => !isModelCall(row)))

function providerLabel(provider) {
  return ({ deepseek: 'DeepSeek（云端）', ollama: 'Ollama（本地）', system: '系统审批执行', local: '教务记录查询' })[provider] || provider || '未知来源'
}

const goodRatePercent = computed(() => {
  const { total, good, goodRate } = rating.value
  if (!Number(total)) return null
  return goodRate ?? Number((100 * good / total).toFixed(2))
})

async function loadRating() {
  loadingRating.value = true
  try {
    rating.value = (await aiApi.ratingStats()) || {}
  } catch {
    rating.value = {}
  } finally {
    loadingRating.value = false
  }
}

async function loadStats() {
  loadingStats.value = true
  stats.value = await aiApi.stats()
  loadingStats.value = false
}
async function loadLogs() {
  loadingLogs.value = true
  logs.value = []
  try {
    logs.value = eventId.value ? [await aiApi.event(Number(eventId.value))] : await aiApi.logs(100)
  } catch { /* 统一提示 */ } finally { loadingLogs.value = false }
}
onMounted(() => { loadStats(); loadLogs(); loadRating() })
</script>
<style scoped>
.stats-card { margin-bottom: 16px; }
.system-count { color: var(--sc-muted); font-size: 13px; margin: 12px 0 0; }
.rate-cards { display: grid; grid-template-columns: repeat(3, 1fr); gap: 14px; margin-bottom: 16px; }
.rate-card { display: grid; gap: 6px; padding: 16px 18px; background: var(--sc-surface);
  border: 1px solid var(--sc-border); border-radius: var(--sc-radius); }
.rc-label { color: var(--sc-muted); font-size: 12px; }
.rc-value { color: var(--sc-text); font-family: var(--sc-font-serif); font-size: 26px; line-height: 1.2; }
.rc-value.danger { color: var(--sc-danger); }
.rc-hint { color: var(--sc-faint); font-size: 11px; }
.rc-bar { margin-top: 2px; }
@media (max-width: 760px) {
  .rate-cards { grid-template-columns: 1fr; gap: 10px; }
}
</style>
