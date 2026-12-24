<template>
  <div class="sc-view" v-loading="loading">
    <div class="sc-page-head">
      <div>
        <h1 class="sc-page-title">成绩分布看板</h1>
        <p class="sc-page-sub">本人授课课程的成绩概览与分数段分布（平均及格率按已有成绩的课程计算）</p>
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

    <el-empty v-if="!loading && !courses.length" description="暂无授课课程数据" />

    <div v-else class="course-grid">
      <el-card v-for="(course, index) in courses" :key="course.courseId" shadow="never" class="course-card">
        <template #header>
          <div class="card-head">
            <span>{{ course.courseName }}</span>
            <span class="semester">{{ course.semester || '学期未填写' }}</span>
          </div>
        </template>

        <div class="metric-row">
          <div class="metric">
            <span class="metric-label">平均分</span>
            <span class="metric-value">{{ fmtAvg(course.avgScore) }}</span>
          </div>
          <div class="metric">
            <span class="metric-label">及格率</span>
            <span class="metric-value">{{ course.scoredStudents ? fmtRate(course.passRate) : '待录入' }}</span>
          </div>
          <div class="metric">
            <span class="metric-label">选课人数</span>
            <span class="metric-value">{{ course.totalStudents ?? 0 }}</span>
          </div>
          <div class="metric">
            <span class="metric-label">已录成绩</span>
            <span class="metric-value">{{ course.scoredStudents ?? 0 }}</span>
          </div>
        </div>

        <div v-if="course.scoredStudents" :ref="(el) => setChartEl(el, index)" class="chart"></div>
      </el-card>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, nextTick, onMounted, onUnmounted } from 'vue'
import * as echarts from 'echarts'
import { dashboardApi } from '../../api'

// 分数段固定五档,顺序与后端 distribution 的 key 一一对应
const BUCKET_KEYS = ['90-100', '80-89', '70-79', '60-69', 'below60']
const BUCKET_LABELS = ['90-100', '80-89', '70-79', '60-69', '60以下']

const loading = ref(false)
const summary = ref({})
const courses = ref([])
const chartEls = []
const charts = []

const cards = computed(() => {
  const s = summary.value
  return [
    { label: '授课课程数', value: s.courseCount ?? 0, icon: 'Notebook', color: '#2f4a6d' },
    { label: '总选课人次', value: s.totalStudents ?? 0, icon: 'User', color: '#55745a' },
    { label: '平均及格率', value: s.scoredStudents ? fmtRate(s.avgPassRate) : '—', icon: 'DataLine', color: '#845c3d' },
    { label: '已录成绩人次', value: s.scoredStudents ?? 0, icon: 'EditPen', color: '#6d5a7a' }
  ]
})

/** 后端及格率是 0~1 小数,展示时换算成百分比 */
function fmtRate(rate) {
  return `${Math.round((Number(rate) || 0) * 100)}%`
}

/** 均分为 null 表示该课还没有任何成绩 */
function fmtAvg(avg) {
  return avg === null || avg === undefined ? '—' : Number(avg).toFixed(1)
}

function setChartEl(el, index) {
  chartEls[index] = el
}

function disposeCharts() {
  charts.forEach((chart) => chart.dispose())
  charts.length = 0
}

/** 每门课一张五档柱状图,数据来自 course.distribution */
function renderCourseCharts() {
  disposeCharts()
  courses.value.forEach((course, index) => {
    const el = chartEls[index]
    if (!el) return
    const chart = echarts.init(el)
    charts.push(chart)
    const dist = course.distribution || {}
    chart.setOption({
      tooltip: {
        trigger: 'axis',
        axisPointer: { type: 'shadow' },
        backgroundColor: '#fffdf8',
        borderColor: '#e2d9c8',
        textStyle: { color: '#2b2a27' }
      },
      grid: { left: 36, right: 16, top: 18, bottom: 28 },
      xAxis: {
        type: 'category',
        data: BUCKET_LABELS,
        axisLine: { lineStyle: { color: '#e2d9c8' } },
        axisTick: { show: false },
        axisLabel: { color: '#756c5f', fontSize: 11 }
      },
      yAxis: {
        type: 'value',
        minInterval: 1,
        splitLine: { lineStyle: { color: '#ece5d8' } },
        axisLabel: { color: '#756c5f', fontSize: 11 }
      },
      series: [{
        type: 'bar',
        barWidth: '46%',
        itemStyle: { color: '#2f4a6d', borderRadius: [2, 2, 0, 0] },
        data: BUCKET_KEYS.map((key) => Number(dist[key] || 0))
      }]
    })
  })
}

const onResize = () => charts.forEach((chart) => chart.resize())

async function load() {
  loading.value = true
  try {
    const data = await dashboardApi.teacher()
    summary.value = data?.summary || {}
    courses.value = Array.isArray(data?.courses) ? data.courses : []
    // 课程卡片由 v-for 渲染,等 DOM 就绪后再初始化图表容器
    await nextTick()
    renderCourseCharts()
  } catch { /* 错误提示由 axios 拦截器统一处理 */ }
  loading.value = false
}

onMounted(() => {
  load()
  window.addEventListener('resize', onResize)
})

onUnmounted(() => {
  window.removeEventListener('resize', onResize)
  disposeCharts()
})
</script>

<style scoped>
.stat-row { row-gap: 14px; margin-bottom: 14px; }
.stat-card .stat-inner { display: flex; align-items: center; gap: 16px; padding: 4px 8px; }
.stat-num { font-family: var(--sc-font-sans); font-size: 28px; font-weight: 600; color: var(--sc-text); }
.stat-inner .el-icon { border-radius: 8px; background: var(--sc-primary-soft); padding: 8px; width: 40px; height: 40px; flex: none; }
.stat-label { color: var(--sc-muted); font-size: 11.5px; }

.course-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(420px, 1fr)); gap: 14px; }
.card-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.semester { color: var(--sc-muted); font-family: var(--sc-font-sans); font-size: 12px; font-weight: 400; }
.metric-row { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; }
.metric { display: flex; flex-direction: column; gap: 4px; padding: 10px 12px; background: var(--sc-surface-2); border-radius: var(--sc-radius-sm); }
.metric-label { color: var(--sc-muted); font-size: 11.5px; }
.metric-value { color: var(--sc-text); font-size: 18px; font-weight: 600; line-height: 1.3; font-variant-numeric: tabular-nums; }
.chart { height: 220px; margin-top: 12px; }

@media (max-width: 760px) {
  .stat-card .stat-inner { gap: 10px; padding: 0; }
  .stat-inner .el-icon { width: 28px; height: 28px; padding: 5px; }
  .stat-num { font-size: 22px; }
  .course-grid { grid-template-columns: 1fr; }
  .metric-row { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .chart { height: 180px; }
}
</style>
