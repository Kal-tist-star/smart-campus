<template>
  <div class="bell-wrap">
    <el-badge :value="unread" :hidden="unread === 0" :max="99">
      <el-button text circle class="bell-btn" aria-label="查看通知" @click="open">
        <el-icon :size="19"><Bell /></el-icon>
      </el-button>
    </el-badge>

    <el-drawer v-model="visible" title="通知" size="min(420px, 94vw)">
      <div class="notif-head">
        <span>未读 {{ unread }}</span>
        <el-button v-if="unread > 0" link type="primary" @click="readAll">全部已读</el-button>
      </div>
      <p v-if="loading">正在读取通知…</p>
      <p v-else-if="failed">通知读取失败 <el-button link @click="open">重试</el-button></p>
      <el-empty v-else-if="list.length === 0" description="暂无通知" />
      <button v-for="n in list" :key="n.id" class="notif-item" :class="{ unread: !n.isRead }"
           @click="openNotif(n)">
        <div class="n-title">
          <span v-if="!n.isRead" class="dot"></span>{{ n.title }}
        </div>
        <div class="n-content">{{ n.content }}</div>
        <div class="n-time">{{ fmt(n.createTime) }}</div>
      </button>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { useRouter } from 'vue-router'
import { notificationApi } from '../api'
import { getRole, ROLE } from '../utils/auth'

const router = useRouter()
const visible = ref(false)
const unread = ref(0)
const list = ref([])
const loading = ref(false)
const failed = ref(false)
let timer = null

onMounted(() => {
  loadCount()
  timer = setInterval(loadCount, 60000)
})
onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})

async function loadCount() {
  try { unread.value = await notificationApi.unreadCount() } catch { /* ignore */ }
}

async function open() {
  visible.value = true
  loading.value = true
  failed.value = false
  try { list.value = await notificationApi.list() } catch { failed.value = true; list.value = [] }
  finally { loading.value = false }
}

async function openNotif(n) {
  if (!n.isRead) {
    try {
      await notificationApi.read(n.id)
      n.isRead = 1
      unread.value = Math.max(0, unread.value - 1)
    } catch { /* ignore */ }
  }
  visible.value = false
  if (n.relatedType === 'EVENT' || n.relatedType === 'CALENDAR') {
    return router.push({path:n.relatedType==='EVENT'?'/home':'/schedule',query:{reminder:Date.now()}})
  }
  if (n.relatedType === 'ACADEMIC') return router.push({ path: '/academic', query: { tab: 'general', reminder: Date.now() } })
  const path = getRole() === ROLE.STUDENT ? '/ai' : '/approvals'
  const query = n.relatedType === 'APPROVAL' && n.relatedId ? { requestId: n.relatedId } : {}
  router.push({ path, query })
}

async function readAll() {
  try {
    await notificationApi.readAll()
    list.value.forEach((n) => { n.isRead = 1 })
    unread.value = 0
  } catch { /* ignore */ }
}

function fmt(t) {
  return t ? String(t).replace('T', ' ').slice(0, 16) : ''
}
</script>

<style scoped>
.bell-wrap { display: flex; align-items: center; }
.bell-btn { color: var(--sc-muted); }
.notif-head { display: flex; align-items: center; justify-content: space-between;
  font-size: 11px; color: var(--sc-muted); margin-bottom: 8px; }
.notif-item { width: 100%; text-align: left; background: transparent; border: 0; padding: 11px 6px; border-bottom: 1px solid var(--sc-border); cursor: pointer; }
.notif-item:hover { background: var(--sc-surface-2); }
.notif-item.unread { background: var(--sc-accent-soft); }
.n-title { font-size: 12.5px; font-weight: 600; color: var(--sc-text); display: flex; align-items: center; gap: 6px; }
.dot { width: 6px; height: 6px; border-radius: 50%; background: var(--sc-primary); display: inline-block; }
.n-content { font-size: 11.5px; color: var(--sc-muted); margin-top: 4px; line-height: 1.6; }
.n-time { font-size: 10px; color: var(--sc-faint); margin-top: 4px; }
</style>
