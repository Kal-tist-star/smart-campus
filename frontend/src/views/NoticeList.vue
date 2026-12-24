<template>
  <div class="sc-view">
    <header class="sc-page-head"><h1 class="sc-page-title">公告通知</h1></header>
    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <span>公告列表</span>
          <div class="head-right">
            <el-button plain @click="policiesVisible = true">查阅演示规章</el-button>
            <el-input v-model="keyword" placeholder="搜索公告标题" clearable style="width: 240px"
                      @keyup.enter="load(1)" @clear="load(1)">
              <template #append><el-button @click="load(1)">搜索</el-button></template>
            </el-input>
            <el-button v-if="isAdmin" type="primary" @click="openPublish">发布公告</el-button>
          </div>
        </div>
      </template>
      <el-table class="notice-table" :data="list" v-loading="loading">
        <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
        <el-table-column prop="targetType" label="发布对象" width="110">
          <template #default="{ row }">{{ targetText(row.targetType) }}</template>
        </el-table-column>
        <el-table-column prop="createTime" label="发布时间" width="180">
          <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button link type="primary" @click="view(row)">查看</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="mobile-notice-list">
        <button v-for="row in list" :key="row.id" class="mobile-notice-card" @click="view(row)">
          <div class="mn-head">
            <b>{{ row.title }}</b>
            <el-tag size="small">{{ targetText(row.targetType) }}</el-tag>
          </div>
          <div class="mn-meta">{{ formatDateTime(row.createTime) }}</div>
        </button>
        <el-empty v-if="list.length === 0" description="暂无公告" />
      </div>
      <el-pagination style="margin-top:12px;justify-content:flex-end" background layout="total, prev, pager, next"
        :total="total" :page-size="size" :current-page="page" @current-change="load" />
      <el-dialog v-model="policiesVisible" title="演示规章" width="min(620px, 94vw)">
        <p class="policy-scope">适用于本平台演示。学校现行制度以校方公布的文件为准。</p>
        <details v-for="policy in policies" :key="policy.name" class="policy">
          <summary>{{ policy.name }}</summary>
          <template v-for="section in policy.sections" :key="section.title">
            <h3 v-if="section.title">{{ section.title }}</h3>
            <p>{{ section.body }}</p>
          </template>
        </details>
      </el-dialog>
      <el-dialog v-model="visible" :title="current?.title" width="min(640px, 94vw)">
        <div class="meta">{{ targetText(current?.targetType) }} · {{ formatDateTime(current?.createTime) }}</div>
        <div class="content">{{ current?.content }}</div>
        <template #footer>
          <EventReview v-if="isAdmin && current && current.targetType!=='TEACHER'" :key="current.id" :notice="current"/>
        </template>
      </el-dialog>

      <el-dialog v-model="publishVisible" title="发布公告" width="min(560px,94vw)">
        <el-form label-width="80px">
          <el-form-item label="标题" required>
            <el-input v-model="publishForm.title" maxlength="100" show-word-limit
                      placeholder="公告标题" />
          </el-form-item>
          <el-form-item label="发布对象" required>
            <el-select v-model="publishForm.targetType" style="width: 100%">
              <el-option label="全体" value="ALL" />
              <el-option label="学生" value="STUDENT" />
              <el-option label="教师" value="TEACHER" />
            </el-select>
          </el-form-item>
          <el-form-item label="内容" required>
            <el-input v-model="publishForm.content" type="textarea" :rows="6" maxlength="2000"
                      show-word-limit placeholder="公告内容" />
          </el-form-item>
        </el-form>
        <template #footer>
          <span v-if="publishing" class="publish-hint">正在同步知识库索引，公告较多时需等一两秒…</span>
          <el-button :disabled="publishing" @click="publishVisible = false">取消</el-button>
          <el-button type="primary" :loading="publishing" @click="publish">
            {{ publishing ? '更新索引中' : '发布' }}
          </el-button>
        </template>
      </el-dialog>
    </el-card>
  </div>
</template>

<script setup>
import { reactive, ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import request, { noticeApi } from '../api'
import { useRoute } from 'vue-router'
import EventReview from '../components/EventReview.vue'
const route=useRoute()
import { getRole, ROLE } from '../utils/auth'
import { formatDateTime } from '../utils/format'

const list = ref([])
const total = ref(0)
const page = ref(1)
const size = 10
const keyword = ref('')
const policiesVisible = ref(false)
// Both the reader and the assistant use the same versioned demonstration documents.
// 直接从前端资产导入，构建不再依赖 backend 源码目录
const policyFiles = import.meta.glob('@/assets/policies/*.md', {
  query: '?raw', import: 'default', eager: true
})
const policies = Object.entries(policyFiles).map(([path, source]) => ({
  name: path.split('/').pop().replace(/\.md$/, ''),
  sections: source.replace(/^# [^\n]*\n/, '').trim().split(/^## /m).filter(Boolean).map(part => {
    const [title, ...lines] = part.trim().split(/\r?\n/)
    return { title, body: lines.join('\n').trim() }
  })
}))
const loading = ref(false)
const visible = ref(false)
const current = ref(null)
const isAdmin = getRole() === ROLE.ADMIN
const publishVisible = ref(false)
const publishing = ref(false)
const publishForm = reactive({ title: '', content: '', targetType: 'ALL' })

function targetText(t) { return t === 'STUDENT' ? '学生' : t === 'TEACHER' ? '教师' : '全体' }
function view(row) { current.value = row; visible.value = true }

function openPublish() {
  publishForm.title = ''
  publishForm.content = ''
  publishForm.targetType = 'ALL'
  publishVisible.value = true
}

async function publish() {
  if (!publishForm.title.trim() || !publishForm.content.trim()) {
    return ElMessage.warning('标题和内容不能为空')
  }
  publishing.value = true
  try {
    await noticeApi.save({
      title: publishForm.title.trim(),
      content: publishForm.content.trim(),
      targetType: publishForm.targetType
    })
    ElMessage.success('公告已发布，检索以知识库索引状态为准')
    publishVisible.value = false
    await load(1)
  } catch { /* 拦截器已提示 */ } finally {
    publishing.value = false
  }
}

async function load(p = 1) {
  page.value = p
  loading.value = true
  const data = await noticeApi.page({ pageNum: p, pageSize: size, keyword: keyword.value || undefined })
  list.value = data?.records || []
  total.value = data?.total || 0
  loading.value = false
}
onMounted(async () => {
  await load(1)
  if (Number(route.query.notice)>0) {
    try {
      const item=await request.get('/notice/'+Number(route.query.notice))
      if (item) view(item)
    } catch { /* 原文不可见 */ }
  }
})
</script>
<style scoped>
.card-head { display: flex; justify-content: space-between; align-items: center; }
.publish-hint { margin-right: 12px; color: var(--sc-faint); font-size: 12px; }
.head-right { display: flex; gap: 10px; align-items: center; }
.meta { color: var(--sc-faint); font-size: 11px; margin-bottom: 10px; }
.content { color: var(--sc-regular); line-height: 1.9; white-space: pre-wrap; }
.policy-scope { margin: 0 0 14px; color: var(--sc-regular); }
.policy { padding: 12px 2px; border-top: 1px solid var(--sc-border); }
.policy summary { cursor: pointer; color: var(--sc-text); font-weight: 600; }
.policy h3 { margin: 16px 0 4px; font-size: 15px; }
.policy p { margin: 0; color: var(--sc-regular); line-height: 1.75; white-space: pre-line; }
.mobile-notice-list { display: none; }
.mobile-notice-card { display: block; width: 100%; padding: 12px 0; border: 0; border-top: 1px solid var(--sc-border); background: transparent; text-align: left; color: inherit; }
.mn-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; }
.mn-head b { color: var(--sc-text); font-size: 12px; font-weight: 600; line-height: 1.5; }
.mn-meta { margin-top: 4px; color: var(--sc-faint); font-size: 12px; }
@media (max-width: 760px) {
  .card-head { flex-direction: column; align-items: stretch; gap: 10px; }
  .head-right { flex-direction: column; align-items: stretch; }
  .head-right :deep(.el-input) { width: 100% !important; }
  .head-right :deep(.el-button) { width: 100%; }
  .notice-table { display: none; }
  .mobile-notice-list { display: block; }
}
</style>
