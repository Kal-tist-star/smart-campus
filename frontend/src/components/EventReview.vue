<template>
  <el-button type="primary" :loading="busy" @click="extract">提取校园待办</el-button>
  <el-dialog append-to-body v-model="open" title="核对校园待办" width="min(760px,94vw)" :close-on-click-modal="false">
    <div class="review" v-if="data">
      <small>{{ data.provider }} · 草案未发布，请逐项核对原文和适用范围</small>
      <div class="options">
        <el-button v-for="(row,i) in data.drafts" :key="i" :type="choice===i?'primary':''" @click="select(row,i)">草案 {{ i+1 }}</el-button>
        <el-button @click="select({},-1)">手动补录</el-button>
      </div>
      <details v-if="data.versions.length">
        <summary>已发布版本与更正记录（{{ data.versions.length }}）</summary>
        <div class="options" v-for="v in data.versions" :key="v.eventId+v.revision">
          {{ v.title }} · V{{ v.revision }} · {{ String(v.deadline).replace('T',' ') }} · {{ v.withdrawn?'已撤销':v.reviewer }}
          <el-button link type="primary" v-if="latest(v) && !v.withdrawn" @click="select(v,-2)">更正或撤销</el-button>
        </div>
      </details>
      <blockquote>{{ data.source.content.split(/\r?\n/)[form.paragraph-1] || '请核对原文行号' }}</blockquote>
      <el-alert v-if="form.issues?.length" :title="form.issues.join(' · ')" type="warning" show-icon :closable="false"/>
      <el-form label-position="top" class="grid" @submit.prevent>
        <el-form-item label="事件名称"><el-input v-model="form.title" maxlength="100"/></el-form-item>
        <el-form-item label="原文行号"><el-input-number v-model="form.paragraph" :min="1" :max="data.source.content.split(/\r?\n/).length"/></el-form-item>
        <el-form-item label="适用年级"><el-input v-model="form.grade" placeholder="如 2023，全部填 ALL"/></el-form-item>
        <el-form-item label="适用专业"><el-select v-model="form.majorId" clearable placeholder="全部专业"><el-option v-for="m in data.majors" :key="m.id" :label="m.name" :value="m.id"/></el-select></el-form-item>
        <el-form-item label="截止时间（北京时间）"><el-input v-model="form.deadline" type="datetime-local"/></el-form-item>
        <el-form-item label="校内办理入口"><el-select v-model="form.entryPath"><el-option v-for="(label,path) in paths" :key="path" :value="path" :label="label"/></el-select></el-form-item>
        <el-form-item label="地点"><el-input v-model="form.place" maxlength="100"/></el-form-item>
        <el-form-item label="所需材料"><el-input v-model="form.materials" maxlength="300"/></el-form-item>
      </el-form>
      <el-checkbox v-model="confirmed">已核对范围、原文与时间</el-checkbox>
      <div class="options">
        <el-button type="primary" :disabled="!confirmed || busy" @click="save(false)">{{ form.eventId?'确认更正':'确认发布待办' }}</el-button>
        <el-button v-if="form.eventId" type="danger" plain :disabled="!confirmed || busy" @click="save(true)">撤销本项</el-button>
      </div>
    </div>
  </el-dialog>
</template>
<script setup>
import { ref,watch } from 'vue'
import request from '../api'
import { ElMessage, ElMessageBox } from 'element-plus'
const props=defineProps({notice:Object})
const open=ref(false),busy=ref(false),confirmed=ref(false),choice=ref(0),data=ref(null),form=ref({})
const paths={'/notices':'查看原文与线下渠道','/courses':'课程与选课','/exams':'考试与请假','/schedule':'我的课表'}
const latest=v=>!data.value.versions.some(x=>x.eventId===v.eventId && x.revision>v.revision)
function select(row,index){
  choice.value=index
  form.value={paragraph:1,entryPath:'/notices',...row}
  confirmed.value=false
}
watch(form,()=>{confirmed.value=false},{deep:true})
async function extract(){
  busy.value=true
  try {
    data.value=await request.post('/events/extract/'+props.notice.id)
    select(data.value.drafts[0]||{},0)
    open.value=true
  } catch { /* 统一请求提示 */ } finally { busy.value=false }
}
async function save(withdraw){
  if (!confirmed.value || busy.value) return
  busy.value=true
  try {
    if (withdraw) await ElMessageBox.confirm('将关闭该事件的办理入口并取消后续提醒。','确认撤销')
    const payload={...form.value,noticeId:data.value.source.id,sourceHash:data.value.source.sourceHash,confirmed:true,withdraw}
    const id=await request.post('/events/publish',payload)
    const version={...form.value,eventId:id,revision:(form.value.revision||0)+1,withdrawn:withdraw,reviewer:'本人'}
    data.value.versions.unshift(version)
    if (choice.value>=0) data.value.drafts[choice.value]=version
    select(version,choice.value)
    if (withdraw) open.value=false
    ElMessage.success(withdraw?'已撤销待办':'待办已发布')
  } catch { /* 取消或请求失败，保留输入 */ } finally { busy.value=false }
}
</script>
<style scoped>
.review{line-height:1.6;overflow-wrap:anywhere}
.options{display:flex;align-items:center;gap:8px;flex-wrap:wrap;margin:10px 0}
.options button{margin:0}
summary{cursor:pointer;color:var(--sc-primary)}
blockquote{border-left:3px solid var(--sc-accent);padding:9px 14px;background:var(--sc-surface-2);margin:14px 0}
.grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px 18px;margin:14px 0}
.grid :deep(.el-form-item){margin:0;min-width:0}
@media(max-width:560px){.grid{grid-template-columns:1fr}}
</style>
