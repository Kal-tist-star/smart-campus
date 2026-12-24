<template>
  <div class="sc-view">
    <header class="sc-page-head"><h1 class="sc-page-title">基础数据管理</h1></header>
    <el-card shadow="never">
      <el-tabs v-model="active" @tab-change="onTabChange">
        <el-tab-pane v-for="mod in modules" :key="mod.key" :name="mod.key" :label="mod.title">
          <div class="toolbar">
            <el-input v-model="mod.query" :placeholder="`搜索${mod.title}...`" clearable style="width:220px"
                      @keyup.enter="load(mod)" @clear="load(mod)" />
            <div class="toolbar-actions">
              <el-button v-if="mod.key === 'student'" :loading="exportingStudents" @click="exportStudents">
                导出学生名单
              </el-button>
              <el-button type="primary" :icon="'Plus'" @click="openEdit(mod, null)">新增</el-button>
            </div>
          </div>
          <el-table :data="mod.rows" v-loading="mod.loading" size="default">
            <el-table-column v-for="col in mod.columns.filter(c => !c.hidden)" :key="col.prop"
              :prop="col.prop" :label="col.label" :width="col.width">
              <template #default="{ row }">
                <span v-if="col.formatter">{{ col.formatter(row[col.prop]) }}</span>
                <span v-else>{{ row[col.prop] }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" :width="150" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openEdit(mod, row)">编辑</el-button>
                <el-button link type="danger" @click="remove(mod, row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
          <el-pagination style="margin-top:12px;justify-content:flex-end" background
            layout="total, prev, pager, next" :total="mod.total" :page-size="mod.size"
            :current-page="mod.page" @current-change="(p) => load(mod, p)" />
        </el-tab-pane>
      </el-tabs>

      <!-- 通用弹窗（非课程模块） -->
      <el-dialog v-model="dialog" :title="`${editing?.title}:${form.id ? '编辑' : '新增'}`" width="480px">
        <el-form label-width="100px">
          <el-form-item v-for="col in editing?.form || []" :key="col.prop" :label="col.label" required>
            <el-select v-if="col.type === 'select'" v-model="form[col.prop]" style="width:100%"
                       :placeholder="`请选择${col.label}`" clearable filterable>
              <el-option v-for="opt in col.options" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
            <el-input-number v-else-if="col.type === 'number'" v-model="form[col.prop]" :min="col.min ?? 0"
                             style="width:100%" />
            <el-input v-else-if="col.type === 'textarea'" v-model="form[col.prop]" type="textarea" :rows="4" />
            <el-input v-else v-model="form[col.prop]" :placeholder="`请输入${col.label}`" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="dialog = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="save">保存</el-button>
        </template>
      </el-dialog>

      <!-- 课程专属弹窗（含排课字段） -->
      <el-dialog v-model="courseDialog" :title="`课程管理:${form.id ? '编辑' : '新增'}`" width="520px">
        <el-form label-width="100px">
          <el-form-item label="课程名称" required>
            <el-input v-model="form.name" placeholder="请输入课程名称" />
          </el-form-item>
          <el-form-item label="学分" required>
            <el-input-number v-model="form.credit" :min="0.5" :step="0.5" style="width:100%" />
          </el-form-item>
          <el-form-item label="课时">
            <el-input-number v-model="form.hours" :min="0" style="width:100%" />
          </el-form-item>
          <el-form-item label="学期" required>
            <el-select v-model="form.semester" style="width:100%" placeholder="请选择学期">
              <el-option label="2026-2027-1" value="2026-2027-1" />
              <el-option label="2025-2026-2" value="2025-2026-2" />
              <el-option label="2025-2026-1" value="2025-2026-1" />
            </el-select>
          </el-form-item>
          <el-form-item label="任课教师">
            <el-select v-model="form.teacherId" style="width:100%" placeholder="请选择教师" clearable filterable>
              <el-option v-for="t in options.teachers" :key="t.id" :label="`${t.name}(${t.id})`" :value="t.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="容量" required>
            <el-input-number v-model="form.capacity" :min="1" style="width:100%" />
          </el-form-item>
          <el-divider>排课信息（选填）</el-divider>
          <el-form-item label="星期">
            <el-select v-model="form.weekday" style="width:100%" placeholder="请选择星期" clearable
                       @change="syncScheduleTime">
              <el-option label="周一" :value="1" />
              <el-option label="周二" :value="2" />
              <el-option label="周三" :value="3" />
              <el-option label="周四" :value="4" />
              <el-option label="周五" :value="5" />
              <el-option label="周六" :value="6" />
              <el-option label="周日" :value="7" />
            </el-select>
          </el-form-item>
          <el-form-item label="开始节次">
            <el-input-number v-model="form.sectionStart" :min="1" :max="10" style="width:100%"
                             @change="syncScheduleTime" />
          </el-form-item>
          <el-form-item label="结束节次">
            <el-input-number v-model="form.sectionEnd" :min="1" :max="10" style="width:100%"
                             @change="syncScheduleTime" />
          </el-form-item>
          <el-form-item label="教室">
            <el-input v-model="form.classroom" placeholder="如：教学楼A101" @input="syncScheduleTime" />
          </el-form-item>
          <el-form-item label="时间文本">
            <el-input v-model="form.scheduleTime" placeholder="自动生成，也可手动修改" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="courseDialog = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="saveCourse">保存</el-button>
        </template>
      </el-dialog>
    </el-card>
  </div>
</template>

<script setup>
import { reactive, ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { departmentApi, majorApi, clazzApi, studentApi, teacherApi, courseApi } from '../../api'

const active = ref('course')
const dialog = ref(false)
const courseDialog = ref(false)
const saving = ref(false)
const exportingStudents = ref(false)
const editing = ref(null)
const form = reactive({})
const options = reactive({ departments: [], majors: [], clazzs: [], teachers: [] })

const WEEKDAY_LABELS = ['', '周一', '周二', '周三', '周四', '周五', '周六', '周日']

/** 根据 weekday / sectionStart / sectionEnd 自动拼 scheduleTime */
function syncScheduleTime() {
  if (!form.weekday || !form.sectionStart) {
    return
  }
  const day = WEEKDAY_LABELS[form.weekday] || ''
  const start = form.sectionStart
  const end = form.sectionEnd || start
  form.scheduleTime = `${day}第${start}-${end}节`
}

function opt(arr, labelKey = 'name') {
  return arr.map((x) => ({ value: x.id, label: `${x[labelKey]}(${x.id})` }))
}

const modules = reactive([
  { key: 'course', title: '课程管理', api: courseApi, page: 1, size: 10, total: 0, rows: [], query: '', loading: false,
    columns: [
      { prop: 'name', label: '课程名称', width: 160 },
      { prop: 'credit', label: '学分', width: 70 },
      { prop: 'hours', label: '课时', width: 70 },
      { prop: 'semester', label: '学期', width: 130 },
      { prop: 'scheduleTime', label: '上课时间', width: 130 },
      { prop: 'classroom', label: '教室', width: 120 },
      { prop: 'capacity', label: '容量', width: 80 },
      { prop: 'selectedCount', label: '已选', width: 70 }
    ],
    form: [
      { prop: 'name', label: '课程名称' },
      { prop: 'credit', label: '学分', type: 'number', min: 0.5 },
      { prop: 'hours', label: '课时', type: 'number' },
      { prop: 'semester', label: '学期' },
      { prop: 'scheduleTime', label: '上课时间' },
      { prop: 'capacity', label: '容量', type: 'number' },
      { prop: 'teacherId', label: '任课教师', type: 'select' }
    ] },
  { key: 'student', title: '学生管理', api: studentApi, page: 1, size: 10, total: 0, rows: [], query: '', loading: false,
    columns: [
      { prop: 'studentNo', label: '学号', width: 110 },
      { prop: 'name', label: '姓名', width: 100 },
      { prop: 'gender', label: '性别', width: 70 },
      { prop: 'classId', label: '班级', width: 80, formatter: (v) => (options.classMap?.[v] ?? v) },
      { prop: 'phone', label: '电话', width: 130 }
    ],
    form: [
      { prop: 'studentNo', label: '学号' },
      { prop: 'name', label: '姓名' },
      { prop: 'gender', label: '性别', type: 'select', options: [{ value: '男', label: '男' }, { value: '女', label: '女' }] },
      { prop: 'classId', label: '班级', type: 'select' },
      { prop: 'phone', label: '电话' }
    ] },
  { key: 'department', title: '院系管理', api: departmentApi, page: 1, size: 10, total: 0, rows: [], query: '', loading: false,
    columns: [{ prop: 'id', label: 'ID', width: 70 }, { prop: 'name', label: '院系名称' }],
    form: [{ prop: 'name', label: '院系名称' }] },
  { key: 'major', title: '专业管理', api: majorApi, page: 1, size: 10, total: 0, rows: [], query: '', loading: false,
    columns: [{ prop: 'id', label: 'ID', width: 70 }, { prop: 'name', label: '专业名称' }, { prop: 'departmentId', label: '所属院系', width: 100, formatter: (v) => (options.depMap?.[v] ?? v) }],
    form: [{ prop: 'name', label: '专业名称' }, { prop: 'departmentId', label: '所属院系', type: 'select' }] },
  { key: 'clazz', title: '班级管理', api: clazzApi, page: 1, size: 10, total: 0, rows: [], query: '', loading: false,
    columns: [{ prop: 'name', label: '班级名称' }, { prop: 'grade', label: '年级', width: 90 },
      { prop: 'majorId', label: '所属专业', width: 100, formatter: (v) => (options.majMap?.[v] ?? v) },
      { prop: 'counselorId', label: '辅导员', width: 110, formatter: (v) => (options.teacherMap?.[v] ?? v) }],
    form: [{ prop: 'name', label: '班级名称' }, { prop: 'grade', label: '年级' },
      { prop: 'majorId', label: '所属专业', type: 'select' },
      { prop: 'counselorId', label: '辅导员', type: 'select' }] },
  { key: 'teacher', title: '教师管理', api: teacherApi, page: 1, size: 10, total: 0, rows: [], query: '', loading: false,
    columns: [{ prop: 'teacherNo', label: '工号', width: 110 }, { prop: 'name', label: '姓名', width: 100 }, { prop: 'title', label: '职称', width: 90 }, { prop: 'departmentId', label: '所属院系', formatter: (v) => (options.depMap?.[v] ?? v) }],
    form: [{ prop: 'teacherNo', label: '工号' }, { prop: 'name', label: '姓名' }, { prop: 'title', label: '职称' }, { prop: 'departmentId', label: '所属院系', type: 'select' }] }
])

function bindOptions(mod) {
  mod.columns.forEach((c) => {
    if (c.prop === 'teacherId' && options.teachers.length) c.options = opt(options.teachers)
    if (c.prop === 'departmentId' && options.departments.length) c.options = opt(options.departments)
    if (c.prop === 'classId' && options.clazzs.length) c.options = opt(options.clazzs)
    if (c.prop === 'majorId' && options.majors.length) c.options = opt(options.majors)
  })
  mod.form.forEach((c) => {
    if (c.type === 'select') {
      if (c.prop === 'teacherId') c.options = opt(options.teachers)
      if (c.prop === 'departmentId') c.options = opt(options.departments)
      if (c.prop === 'classId') c.options = opt(options.clazzs)
      if (c.prop === 'majorId') c.options = opt(options.majors)
      if (c.prop === 'counselorId') c.options = opt(options.teachers)
    }
  })
  options.depMap = Object.fromEntries(options.departments.map((x) => [x.id, x.name]))
  options.majMap = Object.fromEntries(options.majors.map((x) => [x.id, x.name]))
  options.classMap = Object.fromEntries(options.clazzs.map((x) => [x.id, x.name]))
  options.teacherMap = Object.fromEntries(options.teachers.map((x) => [x.id, x.name]))
}

function onTabChange(key) {
  const mod = modules.find((m) => m.key === key)
  if (mod) load(mod)
}

async function load(mod, p = mod.page) {
  mod.page = p
  mod.loading = true
  const data = await mod.api.page({ pageNum: p, pageSize: mod.size, keyword: mod.query || undefined })
  mod.rows = data?.records || []
  mod.total = data?.total || 0
  mod.loading = false
}

function openEdit(mod, row) {
  editing.value = mod
  Object.keys(form).forEach((k) => delete form[k])
  Object.assign(form, row || {})
  bindOptions(mod)
  if (mod.key === 'course') {
    courseDialog.value = true
  } else {
    dialog.value = true
  }
}

async function save() {
  saving.value = true
  try {
    if (form.id) await editing.value.api.update({ ...form })
    else await editing.value.api.save({ ...form })
    ElMessage.success('保存成功')
    dialog.value = false
    load(editing.value)
  } catch { /* 拦截器提示 */ }
  saving.value = false
}

async function saveCourse() {
  saving.value = true
  try {
    // 确保 sectionEnd >= sectionStart
    if (form.sectionStart && form.sectionEnd && form.sectionEnd < form.sectionStart) {
      form.sectionEnd = form.sectionStart
    }
    // 若 weekday/section 有值但 scheduleTime 为空则补生成
    if (form.weekday && form.sectionStart && !form.scheduleTime) {
      syncScheduleTime()
    }
    if (form.id) await courseApi.update({ ...form })
    else await courseApi.save({ ...form })
    ElMessage.success('保存成功')
    courseDialog.value = false
    const courseMod = modules.find(m => m.key === 'course')
    if (courseMod) load(courseMod)
  } catch { /* 拦截器提示 */ }
  saving.value = false
}

/** 导出全部学生名单（后端 EasyExcel 生成 xlsx） */
async function exportStudents() {
  exportingStudents.value = true
  try {
    await studentApi.exportAll()
    ElMessage.success('学生名单已导出')
  } catch { /* 拦截器提示 */ }
  exportingStudents.value = false
}

async function remove(mod, row) {
  await ElMessageBox.confirm(`确认删除「${row.name || row.studentNo || row.teacherNo || row.id}」?`, '提示', { type: 'warning' })
  await mod.api.remove(row.id)
  ElMessage.success('已删除')
  load(mod)
}

onMounted(async () => {
  const [deps, mjs, clzs, tchs] = await Promise.all([
    departmentApi.list(), majorApi.list(), clazzApi.list(), teacherApi.list()])
  options.departments = deps || []
  options.majors = mjs || []
  options.clazzs = clzs || []
  options.teachers = tchs || []
  modules.forEach((m) => bindOptions(m))
  load(modules.find((m) => m.key === 'course'))
})
</script>

<style scoped>
.toolbar { display: flex; justify-content: space-between; margin-bottom: 12px; }
.toolbar-actions { display: flex; align-items: center; gap: 8px; }
</style>
