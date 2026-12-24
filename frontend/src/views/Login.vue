<template>
  <main class="login-page">
    <div class="campus-cover" aria-hidden="true">
      <CampusLeaves :paused="paused" />
    </div>
    <header class="cover-brand">
      <el-icon><School /></el-icon>
      <div><h1>高校教务服务平台</h1><span>SMART CAMPUS</span></div>
      <MotionToggle v-model="paused" />
    </header>
    <section class="identity" aria-labelledby="login-title">
      <div class="form-side">
        <div class="identity-label">统一身份认证</div>
        <h2 id="login-title">登录教务工作台</h2>
        <el-form :model="form" label-position="top" @submit.prevent="onLogin">
          <el-form-item label="登录账号" :error="errors.username" for="campus-account">
            <el-input ref="usernameInput" :disabled="loading" @input="edited('username')" id="campus-account" v-model="form.username" autocomplete="username" placeholder="学号、工号或管理员账号" size="large" clearable
                      :aria-invalid="!!errors.username" :aria-describedby="errors.username ? 'account-error' : undefined" />
            <template #error="{ error }"><span id="account-error" class="el-form-item__error" role="alert">{{ error }}</span></template>
          </el-form-item>
          <el-form-item label="密码" :error="errors.password" for="campus-password">
            <el-input ref="passwordInput" :disabled="loading" @input="edited('password')" id="campus-password" v-model="form.password" autocomplete="current-password" type="password" placeholder="请输入密码" size="large" show-password
                      :aria-invalid="!!errors.password" :aria-describedby="errors.password ? 'password-error' : undefined" />
            <template #error="{ error }"><span id="password-error" class="el-form-item__error" role="alert">{{ error }}</span></template>
          </el-form-item>
          <p v-if="loginError" class="login-error" role="alert">{{ loginError }}</p>
          <el-button ref="submitButton" type="primary" size="large" class="submit" :loading="loading" native-type="submit">
            {{ selectedDemo ? `以${selectedDemo.name}身份登录` : '登录工作台' }} <el-icon><Right /></el-icon>
          </el-button>
        </el-form>
        <fieldset class="demo-accounts">
          <legend>演示账号</legend>
          <div class="roles">
            <button v-for="account in accounts" :key="account.id" type="button" :disabled="loading" :aria-pressed="selectedDemo?.id === account.id" @click="fill(account, $event)">
              {{ account.name }}
            </button>
          </div>
          <p aria-live="polite">{{ selectedDemo ? `已填入${selectedDemo.name}演示账号` : '仅适用于本仓库虚构演示库；不要使用于真实校园。' }}</p>
        </fieldset>
      </div>
    </section>
    <footer class="cover-term"><el-icon><Calendar /></el-icon>{{ SEMESTER_LABEL }}</footer>
  </main>
</template>

<script setup>
import MotionToggle from '../components/MotionToggle.vue'
import CampusLeaves from '../components/CampusLeaves.vue'
import { nextTick, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { login } from '../api'
import { SEMESTER_LABEL } from '../utils/semester'
import { setToken } from '../utils/auth'

const accounts = [
  { id: '9000001', name: '学生' }, { id: 't1001', name: '教师' },
  { id: 't2001', name: '辅导员' }, { id: 'admin', name: '管理员' }
]
const router = useRouter()
const form = reactive({ username: '', password: '' })
const paused = ref(false)
const loading = ref(false)

const usernameInput = ref(null)
const passwordInput = ref(null)
const submitButton = ref(null)
const selectedDemo = ref(null)
const errors = reactive({ username: '', password: '' })
const loginError = ref('')

function edited(field) {
  errors[field] = ''
  loginError.value = ''
  selectedDemo.value = null
}

async function fill(account, event) {
  form.username = account.id
  form.password = 'CampusDemo!2026'
  selectedDemo.value = account
  errors.username = errors.password = loginError.value = ''
  if (event.detail === 0) {
    await nextTick()
    submitButton.value?.$el.focus()
  }
}

async function onLogin() {
  if (loading.value) return
  errors.username = form.username.trim() ? '' : '请输入登录账号'
  errors.password = form.password ? '' : '请输入密码'
  if (errors.username || errors.password) {
    const first = errors.username ? usernameInput : passwordInput
    first.value.focus()
    return
  }
  loginError.value = ''
  loading.value = true
  try {
    const token = await login(form.username.trim(), form.password)
    setToken(token)
    router.push('/home')
  } catch (error) {
    const status = error.businessCode || error.response?.status
    loginError.value = !status || status >= 500
      ? '暂时无法连接教务服务，请稍后重试。'
      : error.response?.data?.message || '账号或密码不正确，请重新输入。'
  }
  loading.value = false
}
</script>

<style scoped>
.login-page {
  isolation: isolate; position: relative; min-height: 100dvh; display: grid;
  place-items: center; padding: 96px 18px;
}
.campus-cover {
  position: fixed; inset: 0; z-index: -1; pointer-events: none;
  background: #423e35 url('../assets/campus-library.svg') center 56% / cover;
}
.campus-cover::after {
  content: ''; position: absolute; inset: 0;
  background: linear-gradient(#101924a6, transparent 29%, transparent 69%, #111922ad);
}
.cover-brand, .cover-term {
  position: absolute; left: 3.8%; right: 3.8%; display: flex; align-items: center;
  gap: 12px; color: white; text-shadow: 0 2px 8px #0009;
}
.cover-brand { top: 30px; }
.cover-brand > .el-icon { width: 44px; height: 44px; background: var(--sc-surface); border-radius: 10px; color: var(--sc-primary); font-size: 26px; }
.cover-brand h1 { font: 600 21px/1.4 var(--sc-font-serif); letter-spacing: 2px; margin: 0; color: white; }
.cover-brand span { font-size: 11px; letter-spacing: 3px; }
.cover-brand .motion-toggle { position: static; margin-left: auto; width: 40px; height: 40px; }
.cover-term { bottom: 26px; font-size: 13px; gap: 8px; }
.identity {
  width: min(432px, 100%); min-width: 0; padding: 38px 40px 32px;
  background: #fffcf5eb; backdrop-filter: blur(20px);
  border: 1px solid #ffffffc9; border-radius: 19px; box-shadow: 0 22px 70px #10192840;
}
.identity-label { display: flex; gap: 10px; justify-content: center; align-items: center; color: var(--sc-accent); letter-spacing: 3px; font-size: 13px; }
.identity-label::before, .identity-label::after { content: ''; width: 32px; height: 1px; background: #bda481; }
.form-side h2 { text-align: center; font-size: 32px; margin: 12px 0 28px; letter-spacing: 1px; }
.login-error { margin: 0 0 12px; color: var(--sc-danger); font-size: 14px; }
.form-side :deep(.el-form-item__label) { color: var(--sc-regular); font-weight: 600; font-size: 14px; }
.form-side :deep(.el-input__wrapper) { min-height: 46px; background: var(--sc-surface); }
.submit { width: 100%; height: 46px; margin-top: 6px; font-size: 15px; }
.submit .el-icon { margin-left: 12px; }
.demo-accounts { border: 0; border-top: 1px solid var(--sc-border); padding: 14px 0 0; margin: 32px 0 0; }
.demo-accounts legend { color: var(--sc-muted); font-size: 13px; padding: 0 10px 0 0; }
.roles { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; }
.roles button { min-height: 36px; background: var(--sc-surface); border: 1px solid var(--sc-border); border-radius: var(--sc-radius-sm); color: var(--sc-regular); }
.roles button:hover, .roles button[aria-pressed=true] { border-color: var(--sc-primary); background: var(--sc-primary-soft); color: var(--sc-primary); }
.demo-accounts p { font-size: 12px; line-height: 1.6; margin: 12px 0 0; color: var(--sc-faint); }
@media (max-width: 550px) {
  .login-page { padding: 82px 14px; }
  .identity { padding: 28px 20px; }
  .cover-brand { top: 18px; gap: 8px; }
  .cover-brand h1 { font-size: 16px; }
  .cover-brand span { font-size: 10px; }
  .form-side h2 { font-size: 26px; margin-bottom: 20px; }
  .roles { gap: 5px; }
  .roles button { padding: 0; font-size: 13px; }
}
.roles button[aria-pressed=true] { background: var(--sc-primary); color: white; }
.form-side :deep(.el-input__wrapper:focus-within) { box-shadow: inset 0 0 0 1px var(--sc-primary), 0 0 0 4px #2f4a6d18; }
@media (prefers-reduced-motion: no-preference) {
  .identity { animation: rise .8s ease-out; }
  .identity:focus-within { animation-duration: 0s; }
  .roles button, .submit, .submit .el-icon { transition: transform .2s, box-shadow .2s; }
  .roles button:hover, .submit:hover { transform: translateY(-2px); box-shadow: 0 5px 12px #263f601a; }
  .submit:hover .el-icon { transform: translateX(5px); }
}
@keyframes rise {
  from { opacity: 0; transform: translateY(40px); }
}
</style>
