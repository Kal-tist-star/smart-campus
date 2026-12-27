<template>
  <div class="sc-view">
    <header class="sc-page-head">
      <div>
        <h1 class="sc-page-title">知识库管理</h1>
        <p class="sc-page-sub">上传教务文档，切片后供智能助手检索并给出引用来源</p>
      </div>
      <div class="head-actions">
        <el-tag :type="kbReady ? 'success' : 'info'" size="small">{{ kbReady ? '知识库已就绪' : '知识库未就绪' }}</el-tag>
        <span class="chunk-total">总切片 <b>{{ chunkText }}</b></span>
        <el-button size="small" :loading="statusLoading" @click="loadStatus">刷新状态</el-button>
        <el-button size="small" type="warning" plain :loading="rebuilding" @click="rebuild">重建索引</el-button>
      </div>
    </header>

    <el-card shadow="never" class="kb-card">
      <template #header><span>上传文档</span></template>
      <el-upload
        ref="uploadRef"
        v-model:file-list="fileList"
        drag
        :auto-upload="false"
        :limit="1"
        accept=".pdf,.docx,.txt,.md"
        :on-exceed="onExceed"
        class="kb-upload">
        <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
        <div class="el-upload__text">把文件拖到这里，或 <em>点击选择</em></div>
        <template #tip>
          <div class="el-upload__tip">支持 PDF / Word(docx) / TXT / Markdown，一次上传一个文件</div>
        </template>
      </el-upload>

      <el-alert type="info" :closable="false" show-icon title="仅上传可向全校师生公开的制度或指南，不得上传个人信息、成绩或内部材料。公开文档仅参与本地模型检索，不会发送到云端。">
        <el-checkbox v-model="publicForCampus">我确认该文档可在校内公开检索</el-checkbox>
      </el-alert>
      <div class="upload-actions">
        <el-button type="primary" :loading="uploading" :disabled="!fileList.length" @click="submitUpload">
          开始上传并解析
        </el-button>
        <span v-if="uploading" class="upload-hint">长文档解析需要一些时间，请勿关闭页面…</span>
      </div>

      <el-alert v-if="uploadError" type="error" :title="uploadError" :closable="false" show-icon class="upload-result" />
      <el-alert v-if="uploadResult" type="success" :closable="false" show-icon class="upload-result"
                :title="`已解析「${uploadResult.fileName}」`">
        <div class="result-line">
          本次新增 <b>{{ uploadResult.chunks }}</b> 个切片，知识库现有 <b>{{ uploadResult.totalChunks }}</b> 个切片
        </div>
      </el-alert>
    </el-card>

    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <span>知识库文档</span>
          <el-button size="small" :loading="loadingDocs" @click="loadDocuments">刷新列表</el-button>
        </div>
      </template>

      <el-alert v-if="docError" type="error" :title="docError" :closable="false" show-icon>
        <el-button link @click="loadDocuments">重试</el-button>
      </el-alert>
      <div v-else v-loading="loadingDocs" class="doc-wrap">
        <el-table v-if="documents.length" :data="documents" size="small">
          <el-table-column prop="title" label="文档标题" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">{{ row.title || row.source || '未命名文档' }}</template>
          </el-table-column>
          <el-table-column prop="source" label="来源文件" min-width="220" show-overflow-tooltip />
          <el-table-column prop="chunks" label="切片数" width="100" />
          <el-table-column prop="scope" label="检索范围" min-width="160" />
          <el-table-column label="更新时间" width="170">
            <template #default="{ row }">{{ row.updateTime ? formatDateTime(row.updateTime) : '-' }}</template>
          </el-table-column>
          <el-table-column min-width="1" />
        </el-table>
        <el-empty v-else-if="!loadingDocs" description="还没有上传过文档" />
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { aiApi } from '../../api'
import { formatDateTime } from '../../utils/format'

const SUPPORTED_EXT = ['.pdf', '.docx', '.txt', '.md']

const uploadRef = ref(null)
const fileList = ref([])
const publicForCampus = ref(false)
const uploading = ref(false)
const uploadResult = ref(null)
const uploadError = ref('')

const kbReady = ref(false)
const totalChunks = ref(0)
const statusLoading = ref(false)
const rebuilding = ref(false)

const documents = ref([])
const loadingDocs = ref(false)
const docError = ref('')

const chunkText = computed(() => (totalChunks.value < 0 ? '—' : totalChunks.value))

async function loadStatus() {
  statusLoading.value = true
  try {
    const status = await aiApi.kbStatus()
    kbReady.value = !!status?.ready
    totalChunks.value = Number(status?.count ?? 0)
  } catch {
    kbReady.value = false
    // 错误提示由 axios 拦截器统一给出
  } finally {
    statusLoading.value = false
  }
}

async function loadDocuments() {
  loadingDocs.value = true
  docError.value = ''
  try {
    const list = await aiApi.kbDocuments()
    documents.value = Array.isArray(list) ? list : (list?.records || [])
  } catch {
    docError.value = '文档列表读取失败，请稍后重试'
  } finally {
    loadingDocs.value = false
  }
}

function onExceed(files) {
  // 只保留最后一个文件，避免 limit=1 时静默忽略新选择
  if (!uploadRef.value || !files?.length) return
  uploadRef.value.clearFiles()
  uploadRef.value.handleStart(files[0])
}

function fileExt(name) {
  const idx = String(name || '').lastIndexOf('.')
  return idx >= 0 ? String(name).slice(idx).toLowerCase() : ''
}

async function submitUpload() {
  if (uploading.value) return
  const file = fileList.value[0]?.raw
  if (!file) {
    ElMessage.warning('请先选择要上传的文件')
    return
  }
  if (!SUPPORTED_EXT.includes(fileExt(file.name))) {
    ElMessage.warning('仅支持 PDF / DOCX / TXT / MD 格式')
    return
  }
  uploading.value = true
  uploadError.value = ''
  uploadResult.value = null
  try {
    const formData = new FormData()
    formData.append('file', file)
    formData.append('publicForCampus', String(publicForCampus.value))
    // 不手动设置 Content-Type，交给浏览器补 multipart boundary
    const data = await aiApi.kbUpload(formData)
    uploadResult.value = {
      fileName: data?.fileName || file.name,
      chunks: data?.chunks ?? 0,
      totalChunks: data?.totalChunks ?? 0
    }
    ElMessage.success(data?.publicForCampus ? '上传成功，已授权校内本地检索' : '上传成功，未授权公开检索')
    fileList.value = []
    publicForCampus.value = false
    await Promise.all([loadDocuments(), loadStatus()])
  } catch (e) {
    const status = e?.response?.status
    uploadError.value = status === 413
      ? '文件过大，请拆分后再上传'
      : status === 415
        ? '文件格式不受支持，请转换为 PDF / DOCX / TXT / MD'
        : '上传失败，请检查文档、模型服务与知识库状态后重试'
  } finally {
    uploading.value = false
  }
}

async function rebuild() {
  try {
    await ElMessageBox.confirm(
      '重建将重新向量化随附制度、公告及已上传的持久片段，保留上传文档及其可见范围；失败保留旧索引。确认继续？',
      '重建知识库索引',
      { type: 'warning', confirmButtonText: '开始重建', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  rebuilding.value = true
  try {
    await aiApi.kbRebuild()
    ElMessage.success('知识库索引已重建')
    await Promise.all([loadStatus(), loadDocuments()])
  } catch {
    // 拦截器已提示
  } finally {
    rebuilding.value = false
  }
}

onMounted(() => {
  loadStatus()
  loadDocuments()
})
</script>

<style scoped>
.head-actions { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.chunk-total { color: var(--sc-muted); font-size: 13px; }
.chunk-total b { color: var(--sc-primary); font-family: var(--sc-font-serif); font-size: 18px; margin-left: 4px; }
.kb-card { margin-bottom: 16px; }
.kb-upload { max-width: 640px; }
.upload-actions { display: flex; align-items: center; gap: 12px; margin-top: 14px; }
.upload-hint { color: var(--sc-faint); font-size: 12px; }
.upload-result { margin-top: 14px; }
.result-line { font-size: 13px; line-height: 1.7; }
.result-line b { color: var(--sc-primary); font-family: var(--sc-font-serif); font-size: 16px; }
.card-head { display: flex; align-items: center; justify-content: space-between; }
.doc-wrap { min-height: 120px; }
@media (max-width: 760px) {
  .head-actions { width: 100%; }
  .kb-upload { max-width: none; }
}
</style>
