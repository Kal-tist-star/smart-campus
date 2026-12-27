<template>
  <main class="sc-view academic">
    <header class="sc-page-head">
      <div>
        <h1 class="sc-page-title">学业进度</h1>
        <p class="sc-page-sub">毕业进度、挂科补救与通识补选。结果由系统按已登记的方案与记录计算，毕业资格由授权人员认定。</p>
      </div>
      <el-radio-group v-model="tab" aria-label="学业进度视图">
        <el-radio-button value="progress">毕业进度</el-radio-button>
        <el-radio-button value="remedy">挂科补救</el-radio-button>
        <el-radio-button value="general">通识补选</el-radio-button>
      </el-radio-group>
    </header>

    <el-alert v-if="state === 'failed'" type="error" :closable="false" show-icon title="未能读取学业记录">
      <p>{{ error }}</p>
      <el-button size="small" @click="load">重试</el-button>
    </el-alert>
    <div v-else-if="state === 'loading'" class="loading" role="status" aria-live="polite">
      <el-skeleton :rows="6" animated />
    </div>

    <template v-else-if="data">
      <!-- 毕业进度 -->
      <section v-if="tab === 'progress'" aria-label="毕业进度">
        <el-alert v-if="data.planStatus !== 'OK'" type="warning" :closable="false" show-icon title="未能匹配正式培养方案">
          <p v-for="i in data.issues" :key="i">{{ i }}</p>
          <p class="faint">以下仅展示已有修读事实。</p>
        </el-alert>
        <template v-if="data.planStatus === 'OK'">
          <el-alert v-for="issue in data.issues" :key="issue" type="warning" :title="issue" :closable="false" />
          <el-alert type="info" :closable="false" show-icon :title="data.plan.title + ' · V' + data.plan.version + (data.plan.isSample ? '（虚构样本）' : '')">
            <p>{{ data.notice }}</p>
          </el-alert>
          <div class="summary" role="table" aria-label="学分汇总">
            <div v-for="s in summaryRows" :key="s.label" class="sum-cell" role="row">
              <b role="cell">{{ s.value }}</b><span role="cell">{{ s.label }}</span>
            </div>
          </div>
          <el-progress :percentage="percent" :show-text="false" :stroke-width="6" aria-label="已获学分占方案总要求比例" />
          <p class="faint progress-note">已获 {{ data.summary.earned }} / {{ data.summary.total }} 学分，尚未获学分 {{ Math.max(0, data.summary.total - data.summary.earned) }}，其中扣除在修及待认定后仍需安排 {{ data.summary.remaining }} 学分<template v-if="data.summary.extraCredits">，另有方案外已获 {{ data.summary.extraCredits }} 学分不计入课程组</template>。</p>

          <div class="two-col">
            <el-card shadow="never" class="groups">
              <template #header><span>课程组要求</span></template>
              <el-table :data="data.groups" size="small" aria-label="课程组学分">
                <el-table-column prop="name" label="课程组" min-width="110" />
                <el-table-column label="已获 / 要求" min-width="110">
                  <template #default="{ row }">{{ num(row.earned) }} / {{ num(row.required) }}</template>
                </el-table-column>
                <el-table-column label="在修" width="70"><template #default="{ row }">{{ num(row.inProgress) }}</template></el-table-column>
                <el-table-column label="状态" width="90">
                  <template #default="{ row }"><el-tag size="small" :type="row.met ? 'success' : 'warning'">{{ row.met ? '已达标' : row.remaining === 0 ? '在修待通过' : '待安排 ' + num(row.remaining) }}</el-tag></template>
                </el-table-column>
              </el-table>
            </el-card>
            <el-card shadow="never" class="gaps">
              <template #header><span>课程记录 <small class="faint">含选修候选，指定必修 {{ data.gaps.filter(g => g.required).length }} 门</small></span></template>
              <el-empty v-if="!data.gaps.length" description="方案内课程全部通过或在修" :image-size="60" />
              <ul v-else class="gap-list">
                <li v-for="g in data.gaps" :key="g.code">
                  <button type="button" class="gap-btn" @click="openTrace(g.code)">
                    <span><b>{{ g.name }}</b><small>{{ g.credits }} 学分 · {{ g.group }}</small></span>
                    <span class="tags"><el-tag v-if="g.required" size="small" type="primary">指定必修</el-tag><el-tag v-else size="small" type="info">选修候选</el-tag>
                      <el-tag size="small" :type="tone(g.status)">{{ statusLabel(g.status) }}</el-tag></span>
                  </button>
                </li>
              </ul>
            </el-card>
          </div>

          <el-card shadow="never" class="map-card">
            <template #header><span>课程依赖地图</span><small class="faint header-note">按建议学期排列，连线为先修关系；点击节点追溯记录</small></template>
            <DependencyMap :nodes="data.nodes" :selected="traceCode" @select="openTrace" />
            <ul class="mobile-nodes" aria-label="课程列表（移动端）">
              <li v-for="n in data.nodes" :key="n.code">
                <button type="button" class="gap-btn" @click="openTrace(n.code)">
                  <span><b>{{ n.name }}</b><small>{{ n.term || '未安排学期' }} · {{ n.prerequisites.length ? '先修 ' + names(n.prerequisites) : '无先修' }}</small></span>
                  <el-tag size="small" :type="tone(n.status)">{{ statusLabel(n.status) }}</el-tag>
                </button>
              </li>
            </ul>
          </el-card>
          <el-card v-if="data.equivalences.length" shadow="never">
            <template #header><span>课程替代认定</span></template>
            <p v-for="e in data.equivalences" :key="e.id" class="equiv">
              《{{ e.original_name }}》 → {{ e.target_course_code }}
              <el-tag size="small" :type="e.status === 'APPROVED' ? 'success' : 'warning'">{{ { PENDING: '待认定', APPROVED: '已认定', REJECTED: '未通过' }[e.status] || e.status }}</el-tag>
              <span v-if="e.basis" class="faint">{{ e.basis }}</span>
            </p>
          </el-card>
        </template>
        <el-card v-else shadow="never">
          <template #header><span>已有修读记录</span></template>
          <el-empty v-if="!data.facts.length" description="暂无已登记成绩" :image-size="60" />
          <el-table v-else :data="data.facts" size="small">
            <el-table-column label="课程" min-width="130">
              <template #default="{ row }">{{ row.name || '课程名称待核实' }}<small class="faint" style="display:block">{{ row.code }}</small></template>
            </el-table-column>
            <el-table-column prop="semester" label="学期" width="120" />
            <el-table-column prop="kind" label="类型" width="100" />
            <el-table-column label="成绩" width="90"><template #default="{ row }">{{ row.score ?? '—' }}</template></el-table-column>
            <el-table-column label="结果"><template #default="{ row }"><el-tag size="small" :type="row.passed ? 'success' : 'danger'">{{ row.passed ? '通过' : '未通过' }}</el-tag></template></el-table-column>
          </el-table>
        </el-card>
      </section>

      <!-- 挂科补救 -->
      <section v-else-if="tab === 'remedy'" aria-label="挂科补救">
        <el-alert v-if="data.issues.length" type="warning" :closable="false" show-icon title="制度匹配待核实">
          <p v-for="i in data.issues" :key="i">{{ i }}</p>
        </el-alert>
        <div v-if="data.rule" class="rule-strip">
          <div><b>{{ data.rule.audience }}</b><span>{{ data.rule.version }} · 本学期可登记重修 {{ data.rule.maxRetake }}</span></div>
          <div class="counts">
            <span><b>{{ data.retakeCount }}</b>可重修</span><span><b>{{ data.overQuota.length }}</b>超出上限</span><span><b>{{ data.makeupCount }}</b>补修（另算）</span>
          </div>
          <a :href="data.rule.source" target="_blank" rel="noopener">制度原文</a>
        </div>
        <p v-if="data.rule" class="faint excerpt">{{ data.rule.excerpt }}</p>
        <p class="faint">办理期限：<template v-if="data.deadline">{{ String(data.deadline).replace('T', ' ').slice(0, 16) }}</template><template v-else>待教务处公布</template></p>
        <el-empty v-if="!data.items.length" description="没有待处理的课程" :image-size="80" />
        <ul class="remedy-list">
          <li v-for="it in data.items" :key="it.code" class="remedy-item">
            <div class="ri-head">
              <b>{{ it.name }}</b>
              <el-tag size="small" type="info">{{ it.categoryLabel }}</el-tag>
              <el-tag v-if="it.inProgress" size="small">在修</el-tag>
              <el-tag v-else-if="it.resit === 'ELIGIBLE'" size="small" type="success">已列入补考名单</el-tag>
              <el-tag v-else-if="it.resit === 'NOT_PUBLISHED'" size="small" type="info">补考名单未发布</el-tag>
              <el-tag v-if="it.overQuota" size="small" type="danger">超出上限</el-tag>
            </div>
            <p class="advice" :class="'tone-' + it.tone">{{ it.advice }}</p>
            <p class="faint basis">依据：{{ it.basis }}<template v-if="it.assessmentCourseId"> · {{ it.assessmentSemester || '学期待核实' }} 教学班 #{{ it.assessmentCourseId }}</template><template v-if="it.scores.length"> · 修读 {{ it.attempts }} 次，成绩 {{ it.scores.join('、') }}</template></p>
          </li>
        </ul>
        <el-alert type="info" :closable="false" show-icon :title="data.manual" />
        <p v-for="a in data.anomalies" :key="a" class="anomaly" role="alert">⚠ {{ a }}</p>
      </section>

      <!-- 通识补选 -->
      <section v-else aria-label="通识补选">
        <el-alert v-if="data.issues.length" type="warning" :closable="false" show-icon title="要求待核实">
          <p v-for="i in data.issues" :key="i">{{ i }}</p>
        </el-alert>
        <div class="ge-grid">
          <el-card shadow="never" class="ge-box">
            <template #header><span>阶段检查</span><small class="faint" v-if="data.checkpoint">{{ data.checkpoint.version }} · 按 {{ data.checkpoint.cutoffSemester }} 末成绩核算</small></template>
            <div class="ge-num"><b>{{ num(data.numbers.stageEarned) }}</b><span>/ {{ num(data.numbers.stageRequired) }} 学分</span></div>
            <el-tag v-if="data.numbers.stageRequired != null" :type="data.numbers.stageShortfall > 0 ? 'warning' : 'success'">{{ data.numbers.stageShortfall > 0 ? '尚缺 ' + num(data.numbers.stageShortfall) + ' 学分' : '达到本次要求' }}</el-tag>
            <p v-if="data.checkpoint" class="faint excerpt">{{ data.checkpoint.excerpt }}</p>
          </el-card>
          <el-card shadow="never" class="ge-box">
            <template #header><span>在校总要求</span><small class="faint" v-if="data.rule">{{ data.rule.version }}</small></template>
            <div class="ge-num"><b>{{ num(data.numbers.earned) }}</b><span>/ {{ num(data.numbers.totalRequired) }} 学分</span></div>
            <el-tag v-if="data.numbers.totalRequired != null" :type="data.numbers.totalShortfall > 0 ? 'warning' : 'success'">{{ data.numbers.totalShortfall > 0 ? '尚缺 ' + num(data.numbers.totalShortfall) + ' 学分' : '已达到' }}</el-tag>
            <p class="faint">在修 {{ num(data.numbers.inProgress) }} 学分 · 预计 {{ num(data.numbers.projected) }} 学分<template v-if="data.numbers.cancelledCredits"> · 停开使预计减少 {{ num(data.numbers.cancelledCredits) }} 学分</template></p>
          </el-card>
        </div>

        <div class="two-col">
          <el-card shadow="never">
            <template #header><span>在修课程</span></template>
            <p v-if="!data.inProgress.length" class="faint">当前没有在修的通识课程</p>
            <p v-for="c in data.inProgress" :key="c.courseId" class="course-line">{{ c.name }} · {{ c.credits }} 学分
              <el-tag v-if="c.online" size="small" type="info">网络课程 · 无固定节次</el-tag></p>
            <template v-if="data.cancelled.length"><hr class="sc-rule"><p class="faint">已停开（保留原记录）</p>
              <p v-for="c in data.cancelled" :key="c.courseId" class="course-line cancelled">{{ c.name }} · {{ c.credits }} 学分 · 已停开</p></template>
          </el-card>
          <el-card shadow="never">
            <template #header><span>办理路径</span></template>
            <p v-if="!data.routes.length" class="faint">当前没有已核实的补选路径，请联系教务处。</p>
            <div v-for="r in data.routes" :key="[r.kind, r.windowId, r.cancelledCourseId].join('-')" class="route">
              <div><b>{{ r.label }}{{ r.originalName ? " · " + r.originalName : "" }}</b><span class="faint" v-if="r.closesAt"> · 截止 {{ String(r.closesAt).replace('T', ' ').slice(0, 16) }}</span></div>
              <p class="faint">{{ r.note || r.excerpt }}</p>
              <el-button v-if="r.online" size="small" type="primary" plain :disabled="!recs.length" @click="openPick(r)">选择课程补选</el-button>
              <a v-if="r.source" :href="r.source" target="_blank" rel="noopener" class="src">通知原文</a>
            </div>
          </el-card>
        </div>

        <el-card shadow="never">
          <template #header><span>可补选课程</span><small class="faint header-note">已按当期开课、资格、时间与容量筛选</small></template>
          <el-table :data="data.recommendations" size="small" aria-label="可补选的通识课程">
            <el-table-column prop="name" label="课程" min-width="130" />
            <el-table-column prop="credit" label="学分" width="70" />
            <el-table-column label="时间" min-width="120"><template #default="{ row }">{{ row.online ? '网络课程' : row.scheduleTime }}</template></el-table-column>
            <el-table-column label="余量" width="80"><template #default="{ row }">{{ row.capacity - row.selectedCount }}</template></el-table-column>
            <el-table-column prop="reason" label="依据" min-width="220" />
          </el-table>
          <el-empty v-if="!data.recommendations.length" description="当前没有符合条件的通识课程" :image-size="60" />
        </el-card>

        <el-card v-if="data.receipts.length" shadow="never">
          <template #header><span>补选回执</span></template>
          <ul class="receipts">
            <li v-for="r in data.receipts" :key="r.receiptNo">
              <b>{{ r.receiptNo }}</b> · {{ r.target.name }}（{{ r.window }}）<span class="faint"> · 在修学分 {{ r.generalElective.inProgressAfter }} · {{ String(r.completedAt).replace('T', ' ').slice(0, 16) }}</span>
            </li>
          </ul>
        </el-card>
      </section>
    </template>

    <el-empty v-else description="暂无学业记录" />

    <!-- 追溯抽屉 -->
    <el-drawer v-model="traceVisible" title="课程记录与认定依据" size="min(480px, 96vw)">
      <p v-if="traceLoading" role="status">正在读取…</p>
      <el-alert v-else-if="traceError" type="error" :closable="false" :title="traceError" />
      <template v-else-if="trace">
        <h3>{{ nodeName(trace.code) }}</h3>
        <template v-if="traceNode">
          <div v-for="(links, label) in { 先修: traceNode.prerequisites, 后继: traceNode.successors }" :key="label">
            <template v-if="links.length">
              {{ label }}
              <el-button v-for="code in links" :key="code" link type="primary" @click="openTrace(code)">{{ nodeName(code) }}</el-button>
            </template>
          </div>
        </template>
        <p class="faint">{{ trace.code }} · {{ statusLabel(traceNode?.status) }}</p>
        <h4>修读与考核记录</h4>
        <el-empty v-if="!trace.attempts.length" description="尚无考核记录" :image-size="50" />
        <ul class="trace-list">
          <li v-for="a in trace.attempts" :key="a.refId"><b>{{ kindLabel(a.kind) }}</b> · {{ a.semester || '—' }} · 成绩 {{ a.score ?? '—' }}
            <el-tag size="small" :type="a.passed ? 'success' : 'danger'">{{ a.passed ? '通过' : '未通过' }}</el-tag>
            <span v-if="a.note" class="faint">{{ a.note }}</span></li>
        </ul>
        <h4>选课记录</h4>
        <p v-if="!trace.selections.length" class="faint">无</p>
        <p v-for="s in trace.selections" :key="s.id" class="faint">{{ s.semester }} · {{ s.status === 3 ? '已停开' : s.status === 1 ? '在修' : '已退课' }} · 记录 #{{ s.id }}</p>
        <template v-if="trace.equivalences.length"><h4>替代认定</h4>
          <p v-for="e in trace.equivalences" :key="e.id" class="faint">{{ e.original_name }} → {{ e.target_course_code }} · {{ e.status }}<template v-if="e.basis"> · {{ e.basis }}</template></p></template>
        <h4>开课安排</h4>
        <p v-if="!trace.offerings.length" class="faint">暂无开课记录</p>
        <p v-for="o in trace.offerings" :key="o.id" class="faint">{{ o.semester }} · 教学班 #{{ o.id }} · {{ o.schedule_time || '未排课' }} · <router-link to="/courses" class="src">去课程页</router-link></p>
        <p class="basis">{{ trace.basis }}</p>
      </template>
    </el-drawer>

    <!-- 补选确认 -->
    <el-dialog v-model="pickVisible" :title="'补选 · ' + (activeRoute?.label || '')" width="min(560px, 96vw)" @closed="picked = null">
      <p class="faint">{{ activeRoute?.excerpt }}</p>
      <el-radio-group v-model="picked" class="pick-list" aria-label="选择要补选的课程">
        <el-radio v-for="c in recs" :key="c.courseId" :value="c.courseId" :disabled="c.capacity - c.selectedCount <= 0" border>
          {{ c.name }} · {{ c.credit }} 学分 · {{ c.online ? '网络课程' : c.scheduleTime }} · 余 {{ c.capacity - c.selectedCount }}
        </el-radio>
      </el-radio-group>
      <p v-if="activeRoute?.kind === 'CANCEL_MAKEUP'" class="faint">本次为停开补选，原停开课程：{{ activeRoute.originalName }}</p>
      <p class="faint">确认后由服务端校验窗口、资格、容量与时间冲突，并生成回执。课程已满时请到课程页申请满员补选审批。</p>
      <p v-if="pickError" class="anomaly" role="alert">{{ pickError }}</p>
      <template #footer>
        <el-button @click="pickVisible = false">取消</el-button>
        <el-button type="primary" :loading="picking" :disabled="!picked" @click="confirmPick">确认补选</el-button>
      </template>
    </el-dialog>
  </main>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { academicApi } from '../../api'
import DependencyMap from '../../components/DependencyMap.vue'

const route = useRoute()
const router = useRouter()
const tab = ref(['progress', 'remedy', 'general'].includes(route.query.tab) ? route.query.tab : 'progress')
watch(tab, t => router.replace({ path: '/academic', query: { ...route.query, tab: t } }))
watch(() => route.query.tab, t => { if (t && t !== tab.value) tab.value = t })

const state = ref('loading')
const error = ref('')
const data = ref(null)
const loaders = { progress: academicApi.progress, remedy: academicApi.remedies, general: academicApi.general }
let loadVersion = 0

async function load() {
  const version = ++loadVersion
  state.value = 'loading'
  error.value = ''
  try {
    const result = await loaders[tab.value]()
    if (version !== loadVersion) return
    data.value = result
  } catch (e) {
    if (version !== loadVersion) return
    error.value = e.response?.data?.message || '请稍后重试'
    state.value = 'failed'
    return
  }
  state.value = 'done'
}
watch(tab, load, { immediate: true })

const num = v => v == null ? '—' : Number(v)
const names = codes => (codes || []).map(c => data.value.nodes.find(n => n.code === c)?.name || c).join('、')
const statusLabel = s => ({ PASSED: '已通过', IN_PROGRESS: '在修', PENDING_RECOGNITION: '待认定', FAILED: '未通过', MISSING: '未修', UNVERIFIED: '待核实' })[s] || s
const tone = s => ({ PASSED: 'success', IN_PROGRESS: 'primary', PENDING_RECOGNITION: 'warning', FAILED: 'danger', MISSING: 'danger', UNVERIFIED: 'info' })[s] || 'info'
const kindLabel = k => ({ NORMAL: '普通修读', RESIT: '补考', RETAKE: '重修', MAKEUP: '补修', EQUIVALENT: '替代认定' })[k] || k
const summaryRows = computed(() => data.value?.summary ? [
  { label: '已获学分', value: num(data.value.summary.earned) }, { label: '在修学分', value: num(data.value.summary.inProgress) },
  { label: '待认定学分', value: num(data.value.summary.pendingRecognition) }, { label: '仍需安排', value: num(data.value.summary.remaining) }
] : [])
const percent = computed(() => data.value?.summary?.total ? Math.min(100, Math.round(data.value.summary.earned / data.value.summary.total * 100)) : 0)

const traceVisible = ref(false)
const traceLoading = ref(false)
const traceError = ref('')
const trace = ref(null)
const traceCode = ref('')
const traceNode = computed(() => data.value?.nodes?.find(n => n.code === trace.value?.code))
const nodeName = code => data.value?.nodes?.find(n => n.code === code)?.name || code
async function openTrace(code) {
  traceCode.value = code
  traceVisible.value = true
  traceLoading.value = true
  traceError.value = ''
  try { trace.value = await academicApi.trace(code) }
  catch (e) { traceError.value = e.response?.data?.message || '读取失败，请重试' }
  finally { traceLoading.value = false }
}

const pickVisible = ref(false)
const activeRoute = ref(null)
const picked = ref(null)
let requestKey
watch(picked, () => { requestKey = crypto.randomUUID() })
const picking = ref(false)
const pickError = ref('')
const recs = computed(() => (data.value?.recommendations || []).filter(c => c.capacity - c.selectedCount > 0))
function openPick(r) { activeRoute.value = r; picked.value = null; pickError.value = ''; pickVisible.value = true }
async function confirmPick() {
  if (!picked.value || picking.value) return
  picking.value = true
  pickError.value = ''
  try {
    const res = await academicApi.select({
      windowId: activeRoute.value.windowId, targetCourseId: picked.value,
      cancelledCourseId: activeRoute.value.cancelledCourseId ?? null,
      idempotencyKey: requestKey
    })
    pickVisible.value = false
    ElMessage.success('补选已生效，回执 ' + res.receiptNo)
    await load()
  } catch (e) {
    pickError.value = e.response?.data?.message || '补选未完成，请重试'
  } finally { picking.value = false }
}
</script>

<style scoped>
.academic { max-width: 1240px; }
p { line-height: 1.7; margin: 8px 0; font-size: 13.5px; }
.faint { color: var(--sc-faint); font-size: 12.5px; }
.loading { padding: 20px; }
.el-alert { margin-bottom: 16px; }
.el-card { margin-bottom: 16px; }
.header-note { margin-left: 10px; font-weight: 400; }
.summary { display: grid; grid-template-columns: repeat(4, 1fr); gap: 1px; background: var(--sc-border); border: 1px solid var(--sc-border); border-radius: var(--sc-radius); overflow: hidden; margin: 16px 0 12px; }
.sum-cell { background: var(--sc-surface); padding: 14px 16px; display: grid; gap: 4px; }
.sum-cell b { font: 600 26px var(--sc-font-serif); color: var(--sc-primary); }
.sum-cell span { font-size: 12px; color: var(--sc-muted); }
.progress-note { margin-top: 6px; }
.two-col { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.two-col .el-card { margin-bottom: 0; }
.map-card, .ge-grid + .two-col { margin-top: 16px; }
.gap-list, .remedy-list, .receipts, .trace-list, .mobile-nodes { list-style: none; margin: 0; padding: 0; }
.gap-list li + li, .remedy-list li + li, .receipts li + li, .trace-list li + li, .mobile-nodes li + li { border-top: 1px solid var(--sc-border); }
.gap-btn { width: 100%; display: flex; justify-content: space-between; align-items: center; gap: 10px; text-align: left; padding: 10px 4px; border: 0; background: transparent; color: var(--sc-text); cursor: pointer; font: inherit; }
.gap-btn:hover { background: var(--sc-surface-2); }
.gap-btn span:first-child { display: grid; gap: 2px; }
.gap-btn small { color: var(--sc-faint); font-size: 11.5px; }
.gap-btn .tags { display: flex; gap: 6px; flex-shrink: 0; }
.mobile-nodes { display: none; }
.equiv { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.rule-strip { display: flex; justify-content: space-between; align-items: center; gap: 16px; flex-wrap: wrap; padding: 14px 16px; background: var(--sc-primary-soft); border-radius: var(--sc-radius); margin-bottom: 8px; }
.rule-strip > div:first-child { display: grid; }
.rule-strip span { font-size: 12px; color: var(--sc-muted); }
.counts { display: flex; gap: 18px; font-size: 12.5px; color: var(--sc-muted); }
.counts b { font: 600 20px var(--sc-font-serif); color: var(--sc-text); margin-right: 4px; }
.excerpt { margin-top: 2px; }
.remedy-item { padding: 12px 4px; }
.ri-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.ri-head b { font-family: var(--sc-font-serif); font-size: 14.5px; }
.advice { font-weight: 600; margin: 6px 0 2px; }
.tone-danger { color: var(--sc-danger); } .tone-warning { color: var(--sc-warning); } .tone-success { color: var(--sc-success); } .tone-info { color: var(--sc-primary); }
.basis { margin: 0; }
.anomaly { color: var(--sc-danger); }
.ge-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.ge-grid .el-card { margin-bottom: 0; }
.ge-num { display: flex; align-items: baseline; gap: 8px; margin-bottom: 8px; }
.ge-num b { font: 600 34px var(--sc-font-serif); color: var(--sc-primary); }
.ge-num span { color: var(--sc-muted); font-size: 13px; }
.course-line { margin: 6px 0; }
.course-line.cancelled { color: var(--sc-faint); text-decoration: line-through; }
.route { padding: 10px 0; border-top: 1px dashed var(--sc-border); display: grid; gap: 4px; justify-items: start; }
.route:first-of-type { border-top: 0; }
.route p { margin: 0; }
.src { color: var(--sc-primary); font-size: 12.5px; }
.pick-list { display: grid; gap: 8px; margin: 12px 0; width: 100%; }
.pick-list :deep(.el-radio) { margin-right: 0; height: auto; padding: 10px 12px; white-space: normal; }
.pick-list :deep(.el-radio.is-bordered.is-checked) { border-color: var(--sc-primary); background: var(--sc-primary-soft); }
.trace-list li, .receipts li { padding: 8px 0; font-size: 13px; display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
h3 { margin: 0; font-size: 20px; } h4 { margin: 16px 0 6px; font-size: 14px; font-family: var(--sc-font-sans); color: var(--sc-muted); }
.basis { margin-top: 16px; padding: 10px 12px; background: var(--sc-surface-2); border-left: 3px solid var(--sc-primary); }
@media (max-width: 980px) {
  .two-col, .ge-grid { grid-template-columns: 1fr; }
  .two-col .el-card, .ge-grid .el-card { margin-bottom: 16px; }
}
@media (max-width: 760px) {
  .summary { grid-template-columns: 1fr 1fr; }
  .mobile-nodes { display: block; margin-top: 4px; }
  .sc-page-head { flex-direction: column; align-items: stretch; }
  .rule-strip { flex-direction: column; align-items: flex-start; }
}
</style>
