<template>
  <div class="sc-view">
    <div class="sc-page-head">
      <div>
        <h1 class="sc-page-title">数据看板</h1>
        <p class="sc-page-sub">平台规模、成绩分布、热门课程与 AI 调用趋势</p>
      </div>
    </div>
    <el-row :gutter="14" class="stat-row">
      <el-col v-for="card in cards" :key="card.label" :xs="12" :sm="6">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-inner">
            <el-icon :size="34" :color="card.color"><component :is="card.icon" /></el-icon>
            <div>
              <div class="stat-num">{{ card.value }}</div>
              <div class="stat-label">{{ card.label }}</div>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="14">
      <el-col :xs="24" :md="10">
        <el-card shadow="never" header="登录账号构成">
          <div ref="roleRef" class="chart"></div>
        </el-card>
      </el-col>
      <el-col :xs="24" :md="14">
        <el-card shadow="never" header="成绩分布(已公布成绩)">
          <div ref="scoreRef" class="chart"></div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="14" style="margin-top:14px">
      <el-col :xs="24" :md="12">
        <el-card shadow="never" header="热门课程(Top5 选课人数)">
          <div ref="hotRef" class="chart"></div>
        </el-card>
      </el-col>
      <el-col :xs="24" :md="12">
        <el-card shadow="never" header="AI 问答调用趋势(近14天)">
          <div ref="trendRef" class="chart"></div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import * as echarts from 'echarts'
import { ElMessage } from 'element-plus'

const summary = ref({})
const roleRef = ref(); const scoreRef = ref(); const hotRef = ref(); const trendRef = ref()
const charts = []

function makeChart(el) {
  const c = echarts.init(el)
  charts.push(c)
  return c
}

function render() {
  const s = summary.value
  const roleCounts = s.roleCounts || {}
  const roleName = { ADMIN: '管理员', TEACHER: '教师', STUDENT: '学生' }
  const palette = ['#2f4a6d', '#55745a', '#a9764f', '#6d5a7a']
  makeChart(roleRef.value).setOption({
    color: palette,
    tooltip: { trigger: 'item', backgroundColor: '#fffdf8', borderColor: '#e2d9c8', textStyle: { color: '#2b2a27' } },
    legend: { bottom: 0, textStyle: { color: '#756c5f' } },
    series: [{
      type: 'pie', radius: ['38%', '65%'], center: ['50%', '44%'],
      data: Object.entries(roleCounts).map(([k, v]) => ({ name: roleName[k] || k, value: v })),
      label: { formatter: '{b}: {c}', color: '#756c5f' }
    }]
  })

  const buckets = ['90-100', '85-89', '80-84', '70-79', '60-69', '60以下']
  const distMap = Object.fromEntries((s.scoreDist || []).map((r) => [String(r.bucket), Number(r.cnt)]))
  makeChart(scoreRef.value).setOption({
    tooltip: { backgroundColor: '#fffdf8', borderColor: '#e2d9c8', textStyle: { color: '#2b2a27' } },
    xAxis: { type: 'category', data: buckets, axisLine: { lineStyle: { color: '#e2d9c8' } }, axisLabel: { color: '#756c5f' } },
    yAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#ece5d8' } }, axisLabel: { color: '#756c5f' } },
    series: [{ type: 'bar', barWidth: '46%', itemStyle: { color: '#2f4a6d', borderRadius: [2, 2, 0, 0] },
      data: buckets.map((b) => distMap[b] || 0) }]
  })

  const hot = s.hotCourses || []
  makeChart(hotRef.value).setOption({
    tooltip: { backgroundColor: '#fffdf8', borderColor: '#e2d9c8', textStyle: { color: '#2b2a27' } },
    grid: { left: 110, right: 24, top: 8, bottom: 24 },
    xAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#ece5d8' } }, axisLabel: { color: '#756c5f' } },
    yAxis: { type: 'category', data: hot.map((c) => c.name).reverse(), axisLine: { lineStyle: { color: '#e2d9c8' } }, axisLabel: { color: '#756c5f' } },
    series: [{ type: 'bar', barWidth: '48%', itemStyle: { color: '#55745a', borderRadius: [0, 2, 2, 0] },
      data: hot.map((c) => c.selectedCount || 0).reverse() }]
  })

  const trend = s.aiTrend || []
  makeChart(trendRef.value).setOption({
    tooltip: { backgroundColor: '#fffdf8', borderColor: '#e2d9c8', textStyle: { color: '#2b2a27' } },
    grid: { left: 40, right: 20, top: 20, bottom: 24 },
    xAxis: { type: 'category', data: trend.map((r) => String(r.day).slice(5)), axisLine: { lineStyle: { color: '#e2d9c8' } }, axisLabel: { color: '#756c5f' } },
    yAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#ece5d8' } }, axisLabel: { color: '#756c5f' } },
    series: [{ type: 'line', smooth: true, areaStyle: { opacity: 0.12, color: '#a9764f' }, itemStyle: { color: '#a9764f' },
      data: trend.map((r) => Number(r.cnt)) }]
  })
}

const cards = ref([])

async function load() {
  const resp = await fetch('/api/dashboard/summary', { headers: { Authorization: `Bearer ${localStorage.getItem('sc_token')}` } })
  const body = await resp.json()
  if (body.code !== 200) return ElMessage.error(body.message)
  summary.value = body.data
  const s = summary.value
  cards.value = [
    { label: '登录账号', value: s.userCount, icon: 'User', color: '#2f4a6d' },
    { label: '课程总数', value: s.courseCount, icon: 'Notebook', color: '#55745a' },
    { label: '选课记录', value: s.selectionCount, icon: 'Checked', color: '#a9764f' },
    { label: '近 14 天 AI 问答', value: s.aiTrend?.reduce((a, r) => a + Number(r.cnt), 0) || 0, icon: 'MagicStick', color: '#6d5a7a' }
  ]
  render()
}

const onResize = () => charts.forEach((c) => c.resize())

onMounted(() => { load(); window.addEventListener('resize', onResize) })
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  charts.forEach((c) => c.dispose())
})
</script>

<style scoped>
.el-row { row-gap: 14px; }
.stat-row { margin-bottom: 14px; }
.stat-card .stat-inner { display: flex; align-items: center; gap: 16px; padding: 4px 8px; }
.stat-num { font-family: var(--sc-font-sans); font-size: 28px; font-weight: 600; color: var(--sc-text); }
.stat-inner .el-icon { border-radius: 8px; background: var(--sc-primary-soft); padding: 8px; width: 40px; height: 40px; flex: none; }
.stat-label { color: var(--sc-muted); font-size: 11.5px; }
.chart { height: 260px; }
@media (max-width: 760px) {
  .stat-card .stat-inner { gap: 10px; padding: 0; }
  .stat-inner .el-icon { width: 28px; height: 28px; padding: 5px; }
  .stat-num { font-size: 22px; }
}
</style>
