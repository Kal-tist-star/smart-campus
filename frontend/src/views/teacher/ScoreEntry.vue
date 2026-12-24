<template>
  <div class="sc-view">
    <header class="sc-page-head"><h1 class="sc-page-title">成绩录入</h1></header>
    <el-card shadow="never">
      <el-tabs v-model="tab" @tab-change="onTabChange">
        <el-tab-pane label="成绩录入" name="entry">
          <div class="entry-bar">
            <el-select v-model="courseId" placeholder="选择本人授课课程" style="width: 260px" clearable filterable @change="load">
              <el-option v-for="c in courses" :key="c.id" :label="`${c.name}(${c.semester})`" :value="c.id" />
            </el-select>
            <el-button type="primary" plain :disabled="!courseId" :loading="exporting" @click="exportScore">
              导出成绩单
            </el-button>
          </div>

          <el-table v-if="courseId" :data="rows" v-loading="loading" style="width:100%">
            <el-table-column prop="studentNo" label="学号" width="120" />
            <el-table-column prop="studentName" label="姓名" width="110" />
            <el-table-column label="成绩" width="120">
              <template #default="{ row }">
                <span v-if="row.score !== null" :class="{ fail: row.score < 60 }">{{ row.score }}</span>
                <el-tag v-else type="info" size="small">未录入</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="成绩类型" width="110">
              <template #default="{ row }">{{ typeText(row.scoreType) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="110">
              <template #default="{ row }">
                <el-button link type="primary" @click="openEdit(row)">录入/修改</el-button>
              </template>
            </el-table-column>
            <el-table-column min-width="1" />
          </el-table>
          <el-empty v-else description="请先选择课程" />
        </el-tab-pane>

        <el-tab-pane label="成绩分析" name="analysis">
          <div class="entry-bar">
            <el-select v-model="analysisCourseId" placeholder="选择课程查看成绩分析" style="width: 300px"
                       clearable filterable @change="loadStats">
              <el-option v-for="c in courses" :key="c.id" :label="`${c.name}(${c.semester})`" :value="c.id" />
            </el-select>
            <span class="analysis-hint">按已录入成绩统计，切换课程自动刷新</span>
          </div>

          <template v-if="analysisCourseId">
            <el-row :gutter="14" class="stat-row">
              <el-col :xs="24" :sm="8">
                <el-card shadow="hover" class="stat-card">
                  <div class="stat-inner">
                    <el-icon :size="30" color="#2f4a6d"><User /></el-icon>
                    <div>
                      <div class="stat-num">{{ stats?.totalCount ?? '—' }} / {{ stats?.totalSelected ?? '—' }} 人</div>
                      <div class="stat-label">已录成绩 / 选课人数</div>
                    </div>
                  </div>
                </el-card>
              </el-col>
              <el-col :xs="24" :sm="8">
                <el-card shadow="hover" class="stat-card">
                  <div class="stat-inner">
                    <el-icon :size="30" color="#55745a"><DataLine /></el-icon>
                    <div>
                      <div class="stat-num">{{ hasStats ? fmtRate(stats.passRate) : '—' }}</div>
                      <div class="stat-label">及格率<span v-if="hasStats">（已录 {{ stats.totalCount }} 人，{{ stats.passCount }} 人及格）</span></div>
                    </div>
                  </div>
                </el-card>
              </el-col>
              <el-col :xs="24" :sm="8">
                <el-card shadow="hover" class="stat-card">
                  <div class="stat-inner">
                    <el-icon :size="30" color="#845c3d"><TrendCharts /></el-icon>
                    <div>
                      <div class="stat-num">{{ hasStats ? fmtAvg(stats.avgScore) : '—' }}</div>
                      <div class="stat-label">平均分</div>
                    </div>
                  </div>
                </el-card>
              </el-col>
            </el-row>

            <div class="analysis-body" v-loading="statsLoading" element-loading-text="正在统计…">
              <el-empty v-if="!statsLoading && !hasStats" description="该课程暂无成绩数据" />
              <div v-if="hasStats" ref="chartEl" class="chart"></div>
            </div>
          </template>
          <el-empty v-else description="请先选择课程" />
        </el-tab-pane>
      </el-tabs>

      <el-dialog v-model="dialog" :title="`录入成绩:${current?.studentName}`" width="420px">
        <el-form label-width="90px">
          <el-form-item label="分数">
            <el-input-number v-model="form.score" :min="0" :max="100" :precision="1" style="width: 100%" />
          </el-form-item>
          <el-form-item label="成绩类型">
            <el-select v-model="form.scoreType" style="width: 100%">
              <el-option label="正常" value="normal" />
              <el-option label="补考" value="retake" />
              <el-option label="重修" value="rebuild" />
            </el-select>
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="dialog = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="save">保存</el-button>
        </template>
      </el-dialog>
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, nextTick, onMounted, onUnmounted } from 'vue'
import { ElMessage } from 'element-plus'
import * as echarts from 'echarts'
import { courseApi, selectionApi, scoreApi } from '../../api'

const courses = ref([])
const courseId = ref(null)
const rows = ref([])
const loading = ref(false)
const saving = ref(false)
const exporting = ref(false)
const dialog = ref(false)
const current = ref(null)
const form = ref({ score: 60, scoreType: 'normal' })

// ---- 成绩分析 ----
const tab = ref('entry')
const analysisCourseId = ref(null)
const stats = ref(null)
const statsLoading = ref(false)
const chartEl = ref(null)
let chart = null
let statsVersion = 0

const hasStats = computed(() => Number(stats.value?.totalCount || 0) > 0)

function typeText(t) { return { normal: '正常', retake: '补考', rebuild: '重修' }[t] || '-' }

/** 及格率按契约是 0~100 的数字；null 表示还没有成绩 */
function fmtRate(rate) {
  return rate === null || rate === undefined ? '—' : `${Math.round(Number(rate) || 0)}%`
}
function fmtAvg(avg) {
  return avg === null || avg === undefined ? '—' : Number(avg).toFixed(1)
}

function openEdit(row) {
  current.value = row
  form.value = { score: row.score ?? 60, scoreType: row.scoreType || 'normal' }
  dialog.value = true
}

async function load() {
  if (!courseId.value) { rows.value = []; return }
  loading.value = true
  rows.value = await selectionApi.byCourse(courseId.value)
  loading.value = false
}

async function save() {
  saving.value = true
  try {
    await selectionApi.score({
      selectionId: current.value.selectionId,
      score: form.value.score,
      scoreType: form.value.scoreType
    })
    ElMessage.success('成绩已保存')
    dialog.value = false
    load()
    // 分析页正看着这门课就顺手刷新
    if (tab.value === 'analysis' && analysisCourseId.value === courseId.value) loadStats()
  } catch { /* 拦截器提示 */ }
  saving.value = false
}

/** 导出当前课程成绩单（后端 EasyExcel 生成 xlsx） */
async function exportScore() {
  if (!courseId.value) { ElMessage.warning('请先选择课程'); return }
  exporting.value = true
  try {
    await selectionApi.exportScore(courseId.value)
    ElMessage.success('成绩单已导出')
  } catch { /* 拦截器提示 */ }
  exporting.value = false
}

/** 拉取课程成绩统计（任务#7） */
async function loadStats() {
  const id = analysisCourseId.value
  const version = ++statsVersion
  disposeChart()
  stats.value = null
  if (!id) return
  statsLoading.value = true
  try {
    const data = await scoreApi.stats(id)
    if (version !== statsVersion) return
    stats.value = data || null
    await nextTick()
    if (version === statsVersion) renderChart()
  } catch {
    if (version === statsVersion) stats.value = null
  } finally {
    if (version === statsVersion) statsLoading.value = false
  }
}

function renderChart() {
  const el = chartEl.value
  if (!el) return
  if (!chart) chart = echarts.init(el)
  const dist = Array.isArray(stats.value?.distribution) ? stats.value.distribution : []
  chart.setOption({
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      backgroundColor: '#fffdf8',
      borderColor: '#e2d9c8',
      textStyle: { color: '#2b2a27' }
    },
    grid: { left: 44, right: 20, top: 34, bottom: 30 },
    xAxis: {
      type: 'category',
      data: dist.map((d) => d.range),
      axisLine: { lineStyle: { color: '#e2d9c8' } },
      axisTick: { show: false },
      axisLabel: { color: '#756c5f', fontSize: 12 }
    },
    yAxis: {
      type: 'value',
      minInterval: 1,
      splitLine: { lineStyle: { color: '#ece5d8' } },
      axisLabel: { color: '#756c5f', fontSize: 11 }
    },
    series: [{
      name: '人数',
      type: 'bar',
      barWidth: '46%',
      itemStyle: { color: '#2f4a6d', borderRadius: [2, 2, 0, 0] },
      label: { show: true, position: 'top', color: '#2b2a27', fontSize: 12 },
      data: dist.map((d) => Number(d.count || 0))
    }]
  }, true)
  chart.resize()
}

function disposeChart() {
  if (chart) { chart.dispose(); chart = null }
}

const onResize = () => chart?.resize()

function onTabChange(name) {
  if (name !== 'analysis') return
  if (!analysisCourseId.value && courses.value.length) {
    analysisCourseId.value = courses.value[0].id
    loadStats()
  } else {
    nextTick(() => chart?.resize())
  }
}

onMounted(async () => {
  // 只列出本人授课课程；管理员会拿到全部
  courses.value = await courseApi.mine()
  window.addEventListener('resize', onResize)
})

onUnmounted(() => {
  window.removeEventListener('resize', onResize)
  disposeChart()
})
</script>
<style scoped>
.entry-bar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin-bottom: 14px; }
.analysis-hint { color: var(--sc-faint); font-size: 12px; }
.stat-row { row-gap: 12px; margin-bottom: 14px; }
.stat-card .stat-inner { display: flex; align-items: center; gap: 14px; padding: 2px 4px; }
.stat-num { font-family: var(--sc-font-sans); font-size: 26px; font-weight: 600; color: var(--sc-text); }
.stat-label { color: var(--sc-muted); font-size: 11.5px; margin-top: 2px; }
.analysis-body { min-height: 300px; }
.chart { height: 340px; width: 100%; }
.fail { color: var(--sc-danger); font-weight: 600; }
@media (max-width: 760px) {
  .chart { height: 260px; }
}
</style>
