<template>
  <el-button type="primary" @click="start">调休与停课</el-button>
  <el-dialog v-model="open" title="核对教学安排" top="3vh" width="min(920px,95vw)" :close-on-click-modal="false">
    <div class="change">
      <div class="line">
        <el-radio-group v-model="mode" :disabled="busy">
          <el-radio-button value="SHIFT">调休 / 补课</el-radio-button>
          <el-radio-button value="PAUSE">停课</el-radio-button>
          <el-radio-button value="UNDO">撤销更正</el-radio-button>
        </el-radio-group>
      </div>
      <template v-if="mode==='SHIFT'">
        <el-input v-model="text" type="textarea" aria-label="调休通知原文" placeholder="粘贴调休通知，例如东校区第六周周六改上第五周周一的课，原周六课程暂停" :rows="2" :disabled="busy" @input="clear"/>
        <div class="line">
          <el-button plain type="primary" :loading="busy" @click="extract" :disabled="!text.trim()">解析调休通知</el-button>
          <small>{{ evidence || '可直接填写下方日期和处置方式' }}</small>
        </div>
      </template>
      <el-form label-position="top" :disabled="busy" class="grid">
        <el-form-item label="校区">
          <el-select v-model="form.campus" placeholder="请选择校区" @change="form.undoId=null">
            <el-option v-for="t in terms" :key="t.campus" :value="t.campus"/>
          </el-select>
        </el-form-item>
        <el-form-item v-if="mode==='UNDO'" label="按上版快照恢复">
          <el-select v-model="form.undoId" placeholder="选择最近发布版本">
            <el-option v-for="x in latest" :key="x.id" :value="x.id" :label="'V'+x.version+' · '+x.publishedAt.replace('T',' ')"/>
          </el-select>
        </el-form-item>
        <el-form-item v-if="mode==='SHIFT'" label="来源教学日"><el-input v-model="form.source" type="date"/></el-form-item>
        <el-form-item v-if="mode!=='UNDO'" :label="mode==='SHIFT'?'目标上课日':'停课日期'"><el-input v-model="form.target" type="date"/></el-form-item>
      </el-form>
      <div v-if="mode==='SHIFT'" class="line">
        <label v-for="item in decisions" :key="item.key">{{ item.name }}
          <el-radio-group v-model="form[item.key]" :aria-label="item.name" :disabled="busy">
            <el-radio :value="true">暂停</el-radio><el-radio :value="false">保留</el-radio>
          </el-radio-group>
        </label>
      </div>
      <p v-if="missing" class="warn">{{ missing }}</p>
      <div v-if="mode==='SHIFT' && mapped.length" class="line">
        <label v-for="x in mapped" :key="x.courseId">{{ x.name }} · 补课教室
          <el-input v-model="form.rooms[x.courseId]" :aria-label="x.name+'补课教室'" :placeholder="x.room" :disabled="busy"/>
        </label>
      </div>
      <el-button type="primary" plain :disabled="!!missing || busy" @click="preview">预览影响</el-button>
      <p role="alert" v-if="error" class="warn">{{ error }}</p>
      <section v-if="result">
        <p>{{ result.semester }} · {{ form.campus }} V{{ plan.term.version }} · {{ result.computedAt.replace('T',' ').slice(0,19) }} 核对</p>
        <div class="compare">
          <article v-for="side in ['before','after']" :key="side">
            <strong>{{ side==='before'?'原安排':'变更后' }} · {{ plan[side].length }} 次</strong>
            <p v-if="!plan[side].length">无固定课次</p>
            <p v-for="(x,i) in plan[side]" :key="i">{{ x.date }} · 第 {{ x.section }} 节<br/><b>{{ x.name }}</b> · {{ x.room }}</p>
          </article>
        </div>
        <el-alert v-for="c in plan.conflicts" :key="c" type="error" :title="c" :closable="false" show-icon/>
        <el-alert v-for="r in plan.review" :key="r" type="warning" :title="r" :closable="false" show-icon/>
        <p v-if="!plan.conflicts.length">未发现师生或教室冲突 · 将通知 {{ plan.recipients.length }} 人</p>
        <el-checkbox v-if="result.token" v-model="confirmed">已核对日期、原课处置与考勤影响</el-checkbox>
        <div class="line"><el-button type="primary" :disabled="!confirmed || !result.token || busy" @click="publish">确认发布校历</el-button>
        <small>仅教务员可发布，预览有效期 10 分钟。</small></div>
      </section>
    </div>
  </el-dialog>
</template>
<script setup>
import { ref,computed,watch } from 'vue'
import { ElMessage } from 'element-plus'
import request from '../api'
const props=defineProps({terms:Array})
const emit=defineEmits(['published'])
const mode=ref('SHIFT'), open=ref(false), busy=ref(false), confirmed=ref(false)
const form=ref({rooms:{}}), history=ref([]), result=ref(null), mapped=ref([])
const text=ref(''), evidence=ref(''), error=ref('')
const plan=computed(()=>result.value?.plan)
const decisions=[{key:'stopSource',name:'来源日是否停课？'},{key:'stopTarget',name:'目标日原课如何处理？'}]
const latest=computed(()=>history.value.filter(x=>x.campus===form.value.campus &&
  x.version===props.terms.find(t=>t.campus===x.campus)?.version))
const missing=computed(()=>{
  const d=form.value
  if(!d.campus) return '请选择校区，核对当前学期的具体日期。'
  if(mode.value==='UNDO') return d.undoId?'':'请选择该校区最近一次已发布的变更。'
  if(!d.target || (mode.value==='SHIFT' && !d.source)) return '请补充具体日期。'
  if(mode.value==='SHIFT') return decisions.find(x=>typeof d[x.key]!=='boolean')?.name
  return ''
})
function clear(){ form.value={rooms:{}}; mapped.value=[]; evidence.value=''; reset() }
function reset(){ result.value=null; confirmed.value=false; error.value='' }
watch(mode,clear)
watch(form,reset,{deep:true})
watch(()=>[form.value.source,form.value.campus,form.value.target],()=>{mapped.value=[];form.value.rooms={}})
async function run(fn){
  busy.value=true
  try { await fn() } catch(e){ error.value=e.message || '处理失败，请重试' }
  finally { busy.value=false }
}
function start(){
  open.value=true; clear(); text.value=''; mode.value='SHIFT'
  run(async()=>{history.value=await request.get('/calendar/history')})
}
function extract(){
  clear()
  run(async()=>{
    const {provider,evidence:quotes,...fields}=await request.post('/calendar/extract',{text:text.value})
    form.value={...fields,rooms:{}}
    evidence.value=quotes.some(Boolean)?provider+' · 原文摘录 '+quotes.filter(Boolean).join(' / '):'按规则识别，请人工核对'
  })
}
function preview(){
  reset()
  run(async()=>{
    result.value=await request.post('/calendar/preview',{...form.value,mode:mode.value})
    if(mode.value==='SHIFT') mapped.value=plan.value.after.filter(x=>x.source===form.value.source && x.date===form.value.target)
  })
}
function publish(){
  if(!confirmed.value || !result.value?.token) return
  const date=form.value.target || Object.keys(plan.value.days).at(-1)
  run(async()=>{
    const receipt=await request.post('/calendar/publish',{token:result.value.token,confirmed:true})
    ElMessage.success('已发布校历 V'+receipt.version+' · 回执 #'+receipt.id)
    open.value=false
    emit('published',date)
  })
}
</script>
<style scoped>
.change{line-height:1.55;overflow-wrap:anywhere}
.line{display:flex;gap:12px 24px;align-items:center;flex-wrap:wrap;margin:12px 0}
.line label{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
.line :deep(.el-radio){margin-right:14px}
.line :deep(.el-input){width:160px}
.grid,.compare{display:grid;gap:12px;grid-template-columns:repeat(3,minmax(0,1fr));margin:10px 0}
.grid :deep(.el-form-item){margin:0;min-width:0}
.compare{grid-template-columns:repeat(2,minmax(0,1fr));margin-bottom:12px}
article{background:var(--sc-surface-2);padding:14px;border-radius:8px}
article:last-child{background:var(--sc-primary-soft)}
article p{margin:8px 0 0}
strong{color:var(--sc-primary);font-size:16px}
.warn{color:#945426}
small{color:var(--sc-muted)}
@media(max-width:600px){.grid,.compare{grid-template-columns:1fr}.line{gap:8px}.line label{width:100%}.line :deep(.el-radio-button__inner){padding:8px 6px;font-size:12px}}
</style>
