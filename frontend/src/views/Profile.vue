<template>
  <div class="sc-view">
    <header class="sc-page-head">
      <div>
        <h1 class="sc-page-title">个人信息</h1>
        <p class="sc-page-sub">查看账号档案，维护联系方式与登录密码。</p>
      </div>
    </header>

    <div class="profile-grid" v-loading="loading">
      <!-- 左：基本信息 + 联系方式 -->
      <el-card shadow="never" class="profile-card">
        <template #header>
          <div class="card-head">
            <span>基本信息</span>
            <el-tag size="small" type="primary">{{ profile.roleLabel || '—' }}</el-tag>
          </div>
        </template>

        <el-descriptions :column="narrow ? 1 : 2" border label-width="92" class="info-desc">
          <el-descriptions-item label="登录名">{{ profile.username || '—' }}</el-descriptions-item>
          <el-descriptions-item label="姓名">{{ profile.name || '—' }}</el-descriptions-item>
          <el-descriptions-item label="角色">{{ profile.roleLabel || '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="isStudent" label="学号">{{ extra.studentNo || '—' }}</el-descriptions-item>
          <el-descriptions-item v-else-if="isTeacher" label="工号">{{ extra.teacherNo || '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="isStudent" label="班级">{{ extra.className || '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="isStudent" label="专业">{{ extra.majorName || '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="isTeacher" label="职称">{{ extra.title || '—' }}</el-descriptions-item>
          <el-descriptions-item v-if="isTeacher" label="所属院系">{{ extra.departmentName || '—' }}</el-descriptions-item>
        </el-descriptions>

        <div class="section-title">联系方式</div>

        <el-form :model="contact" label-position="top" class="contact-form" @submit.prevent>
          <el-form-item v-if="isAdmin" label="邮箱">
            <el-input v-model="contact.email" type="email" maxlength="100" clearable placeholder="name@example.com" />
          </el-form-item>
          <el-form-item v-else label="手机号">
            <el-input v-model="contact.phone" type="tel" maxlength="20" clearable placeholder="7~20 位数字，可含 + 或 -" />
          </el-form-item>
          <div class="form-actions">
            <el-button type="primary" :loading="saving" @click="saveContact">保存联系方式</el-button>
            <el-button :disabled="saving" @click="resetContact">重置</el-button>
          </div>
        </el-form>
      </el-card>

      <!-- 右：修改密码 -->
      <el-card shadow="never" class="profile-card">
        <template #header>
          <div class="card-head"><span>修改密码</span></div>
        </template>

        <el-form
          ref="pwdFormRef"
          :model="pwd"
          :rules="pwdRules"
          label-position="top"
          class="pwd-form"
          @submit.prevent
        >
          <el-form-item label="旧密码" prop="oldPassword">
            <el-input v-model="pwd.oldPassword" type="password" show-password autocomplete="current-password" />
          </el-form-item>
          <el-form-item label="新密码" prop="newPassword">
            <el-input v-model="pwd.newPassword" type="password" show-password autocomplete="new-password" />
          </el-form-item>
          <el-form-item label="确认新密码" prop="confirmPassword">
            <el-input v-model="pwd.confirmPassword" type="password" show-password autocomplete="new-password" />
          </el-form-item>
          <div class="form-actions">
            <el-button type="primary" :loading="pwdSaving" @click="submitPassword">修改密码</el-button>
          </div>
        </el-form>

        <p class="pwd-hint">修改成功后当前登录仍可继续使用，下次登录请使用新密码。</p>
      </el-card>
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { userApi } from '../api'
import { profileRoleLabel } from '../utils/auth'

const loading = ref(false)
const saving = ref(false)
const pwdSaving = ref(false)

const profile = ref({
  username: '',
  name: '',
  role: '',
  roleLabel: '',
  phone: null,
  email: null,
  extra: {}
})

const extra = computed(() => profile.value.extra || {})
const isAdmin = computed(() => profile.value.role === 'ADMIN')
const isTeacher = computed(() => profile.value.role === 'TEACHER')
const isStudent = computed(() => !isAdmin.value && !isTeacher.value)

const contact = reactive({ phone: '', email: '' })
const pwd = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
const pwdFormRef = ref(null)

// el-descriptions 不会自己折行，窄屏手动切单列
const narrow = ref(window.innerWidth <= 760)
function onResize() {
  narrow.value = window.innerWidth <= 760
}

function fillContact() {
  contact.phone = profile.value.phone || ''
  contact.email = profile.value.email || ''
}

async function loadProfile() {
  loading.value = true
  try {
    const data = await userApi.profile()
    profile.value = {
      username: data?.username || '',
      name: data?.name || '',
      role: data?.role || '',
      roleLabel: profileRoleLabel(data),
      phone: data?.phone ?? null,
      email: data?.email ?? null,
      extra: data?.extra || {}
    }
    fillContact()
  } catch (e) {
    // 响应拦截器已统一弹出错误
  } finally {
    loading.value = false
  }
}

function resetContact() {
  fillContact()
}

async function saveContact() {
  const phone = (contact.phone || '').trim()
  if (!isAdmin.value && phone) {
    if (!/^\+?[0-9][0-9-]*$/.test(phone)) {
      return ElMessage.warning('手机号格式不正确')
    }
    const digits = phone.replace(/[+-]/g, '')
    if (digits.length < 7 || digits.length > 20) {
      return ElMessage.warning('手机号需为 7~20 位数字')
    }
  }
  saving.value = true
  try {
    // 只提交当前角色真正有对应字段的那一项：学生/教师没有 email 列，管理员没有 phone 列
    const payload = {}
    if (!isAdmin.value) payload.phone = phone
    if (isAdmin.value) payload.email = (contact.email || '').trim()
    await userApi.updateProfile(payload)
    await loadProfile()
    ElMessage.success('联系方式已保存')
  } catch (e) {
    // 响应拦截器已统一弹出错误
  } finally {
    saving.value = false
  }
}

const pwdRules = {
  oldPassword: [{ required: true, message: '请输入旧密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, message: '新密码至少 6 位', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        if (value && value === pwd.oldPassword) {
          callback(new Error('新密码不能与原密码相同'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        if (value !== pwd.newPassword) {
          callback(new Error('两次输入的新密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

async function submitPassword() {
  try {
    await pwdFormRef.value.validate()
  } catch (e) {
    return
  }
  pwdSaving.value = true
  try {
    await userApi.changePassword({
      oldPassword: pwd.oldPassword,
      newPassword: pwd.newPassword
    })
    ElMessage.success('密码已修改')
    pwdFormRef.value.resetFields()
  } catch (e) {
    // 响应拦截器已统一弹出错误（原密码不正确等）
  } finally {
    pwdSaving.value = false
  }
}

onMounted(() => {
  window.addEventListener('resize', onResize)
  loadProfile()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
})
</script>

<style scoped>
.profile-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.profile-card { min-width: 0; }

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.info-desc :deep(.el-descriptions__label) {
  color: var(--sc-muted);
  font-weight: 500;
}

.info-desc :deep(.el-descriptions__content) {
  color: var(--sc-text);
}

.section-title {
  margin: 22px 0 14px;
  padding-top: 18px;
  border-top: 1px solid var(--sc-border);
  font-family: var(--sc-font-serif);
  font-size: 14px;
  font-weight: 600;
  color: var(--sc-text);
}

.form-actions {
  display: flex;
  gap: 10px;
  padding-top: 2px;
}

.pwd-hint {
  margin: 14px 0 0;
  color: var(--sc-faint);
  font-size: 12px;
  line-height: 1.7;
}

@media (max-width: 760px) {
  .profile-grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
