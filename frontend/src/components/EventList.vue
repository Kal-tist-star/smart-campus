<template>
  <section class="event-list" :class="{ compact }" v-if="items.length || failed || embedded" aria-label="校园待办">
    <header><strong><el-icon><Bell /></el-icon> 校园待办</strong><el-button link type="primary" :loading="busy" @click="load">刷新待办</el-button></header>
    <p v-if="failed" role="alert">未能核对待办，请刷新重试。</p>
    <p v-else-if="!busy && !items.length">目前没有与你相关的校园待办。</p>
    <article v-for="item in items" :key="item.eventId">
      <div class="heading">
        <b>{{ item.title || '原待办已关闭' }}</b>
        <el-tag :type="item.entryPath && !item.handled ? 'warning' : 'info'">{{ item.status }}</el-tag>
      </div>
      <template v-if="item.title">
        <p class="deadline"><s v-if="item.previousDeadline">原定 {{ fmt(item.previousDeadline) }}</s> {{ fmt(item.deadline) }} 截止</p>
        <component :is="compact ? 'details' : 'div'">
          <summary v-if="compact">查看详情与办理</summary>
          <p>适用于{{ item.grade === 'ALL' ? '所有年级' : item.grade + ' 级' }} · {{ item.majorName || '全部专业' }}</p>
          <p>地点 {{ item.place || '请核对原文' }}　材料 {{ item.materials || '请核对原文' }}</p>
          <details><summary>{{ item.noticeTitle }} · 第 {{ item.paragraph }} 行 · V{{ item.revision }}</summary><blockquote>{{ item.quote }}</blockquote></details>
          <div v-if="item.entryPath" class="actions">
            <el-button type="primary" :disabled="busy" @click="go(item)">查看办理入口</el-button>
            <el-button link type="primary" :disabled="busy" @click="change(item,item.subscribed?'mute':'subscribe')">{{ item.subscribed?'取消提醒':'订阅提醒' }}</el-button>
            <el-button link :disabled="busy" @click="change(item,item.handled?'undo':'done')">{{ item.handled?'恢复待办':'标记已处理' }}</el-button>
          </div>
          <small v-if="compact && item.entryPath">标记已处理只更新个人待办，正式办理结果请到对应业务页核对。</small>
        </component>
      </template>
      <p v-else>原办理入口已关闭，请以最新公告为准。</p>
    </article>
    <small v-if="!compact && items.some(i=>i.entryPath)">标记已处理只更新个人待办，正式办理结果请到对应业务页核对。</small>
  </section>
</template>
<script setup>
import { ref, onMounted, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import request from '../api'
import { ElMessage } from 'element-plus'
defineProps({ embedded: Boolean, compact: Boolean })
const route=useRoute(), router=useRouter()
const busy=ref(false), failed=ref(false), items=ref([])
const fmt=t=>String(t).replace('T',' ').slice(0,16)
async function load(){
  busy.value=true
  try { items.value=await request.get('/events/mine'); failed.value=false }
  catch { failed.value=true; items.value=[] }
  finally { busy.value=false }
}
async function change(item,action){
  busy.value=true
  try { await request.post('/events/'+item.eventId+'/'+item.revision+'/'+action) }
  catch { /* 统一请求提示 */ }
  finally { await load() }
}
async function go(item){
  await load()
  const current=items.value.find(x=>x.eventId===item.eventId && x.revision===item.revision)
  if (!current?.entryPath) return ElMessage.warning('待办已变更，请重新核对')
  router.push({path:current.entryPath,query:current.entryPath==='/notices'?{notice:current.noticeId}:{}})
}
onMounted(load)
watch(()=>route.query.reminder,load)
</script>
<style scoped>
.event-list{background:var(--sc-surface,#fff);border:1px solid var(--sc-border);border-radius:12px;padding:16px 20px;margin:12px 0;color:var(--sc-text);font-size:14px;line-height:1.65;overflow-wrap:anywhere}
header,.heading,.actions{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px}
header strong{font-size:17px;color:var(--sc-primary)}
article{padding:14px 0;border-top:1px solid var(--sc-border);margin-top:10px}
.heading b{font-size:16px}
p{margin:4px 0}
.deadline{color:#945426;font-weight:600}
s,small{color:var(--sc-muted);font-weight:400}
summary{cursor:pointer;color:var(--sc-primary)}
blockquote{margin:8px 0;padding:8px 12px;border-left:3px solid var(--sc-accent);background:var(--sc-surface-2)}
.actions{justify-content:flex-start;margin-top:12px;gap:12px}
.actions button{margin:0}
@media(max-width:540px){.event-list{padding:12px}.actions button:first-child{width:100%}}
.event-list.compact { margin:0; padding:12px 18px; max-height:320px; overflow:auto }
.compact article { padding:8px 0 0; margin-top:6px }
.compact .heading b { font-size:14px }
</style>
