<template>
  <el-container class="layout">
    <el-aside width="238px" class="aside">
      <div class="brand">
        <div class="brand-mark" aria-hidden="true"><el-icon><School /></el-icon></div>
        <div class="brand-text">
          <b>教务服务平台</b>
          <span>SMART CAMPUS</span>
        </div>
      </div>

      <nav class="side-nav" aria-label="主要功能">
        <template v-for="(item, idx) in menus" :key="idx">
          <div v-if="item.type === 'label'" class="nav-label">{{ item.title }}</div>
          <router-link v-else :to="item.path" class="nav-item"
                       :class="{ active: route.path === item.path }">
            <el-icon class="nav-icon"><component :is="item.icon" /></el-icon>
            <span>{{ item.title }}</span>
            <span v-if="item.badge" class="nav-badge">{{ item.badge }}</span>
          </router-link>
        </template>
      </nav>

      <div class="side-foot">
        <div class="semester-chip"><el-icon><Calendar /></el-icon>{{ SEMESTER_LABEL }}</div>
        <router-link class="ai-mini" :to="role === ROLE.STUDENT ? '/ai' : '/approvals'">
          <el-icon><MagicStick /></el-icon>
          <div>
            <b>{{ role === ROLE.STUDENT ? 'AI 助手' : '审批中心' }}</b>
            <span>{{ role === ROLE.STUDENT ? '问答 · 办事 · 跟踪' : '审批与教务协同' }}</span>
          </div>
          <el-icon class="arrow"><TopRight /></el-icon>
        </router-link>
      </div>
    </el-aside>

    <el-container>
      <el-header class="header">
        <strong class="mobile-title">{{ currentTitle }}</strong>
        <div class="crumb">
          <span>教务服务平台</span>
          <span class="sep">/</span>
          <b>{{ currentTitle }}</b>
        </div>
        <div class="user-box">
          <NotificationBell />
          <el-tag size="small" effect="plain" :type="roleTag">{{ roleLabel }}</el-tag>
          <el-dropdown trigger="click" @command="onUserCommand">
            <span class="user-trigger">
              <div class="avatar">{{ (displayName || 'U').slice(0, 1).toUpperCase() }}</div>
              <span class="uname" :title="username">{{ displayName }}</span>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="profile">个人信息</el-dropdown-item>
                <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button link class="logout-link" @click="logout">退出登录</el-button>
        </div>
      </el-header>
      <el-main class="main"><div class="content-width"><router-view /></div></el-main>
    </el-container>
    <nav class="mobile-nav" aria-label="主要功能">
      <router-link v-for="item in mobileItems" :key="item.path" :to="item.path"
                   :aria-label="item.title" active-class="current">
        <el-icon><component :is="item.icon" /></el-icon>
        <span>{{ shortLabels[item.path] || item.title }}</span>
      </router-link>
      <button v-if="extraItems.length" :class="{ current: extraItems.some(item => item.path === route.path) }"
              aria-haspopup="dialog" @click="moreVisible = true"><el-icon><MoreFilled /></el-icon>更多</button>
    </nav>
    <el-drawer v-model="moreVisible" title="更多功能" direction="btt" size="auto">
      <nav class="extra-nav" aria-label="更多功能">
        <router-link v-for="item in extraItems" :key="item.path" :to="item.path" @click="moreVisible = false">
          <el-icon><component :is="item.icon" /></el-icon>{{ item.title }}
        </router-link>
      </nav>
    </el-drawer>
  </el-container>
</template>

<script setup>
import { computed, onMounted, provide, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getRole, getUsername, clearAuth, profileRoleLabel, ROLE } from '../utils/auth'
import { userInfo, userApi } from '../api'
import { SEMESTER_LABEL } from '../utils/semester'
import NotificationBell from '../components/NotificationBell.vue'

const route = useRoute()
const router = useRouter()
const role = getRole()
const username = getUsername()
const displayName = ref(username)
const isCounselor = ref(false)
provide('isCounselor', isCounselor)

onMounted(async () => {
  try {
    if (role === ROLE.TEACHER) {
      const profile = await userApi.profile()
      displayName.value = profile?.name || username
      isCounselor.value = profileRoleLabel(profile) === '辅导员'
    } else {
      const info = await userInfo()
      if (info?.realName) displayName.value = info.realName
    }
  } catch { /* 使用账号名兜底 */ }
})

const roleLabel = computed(() => isCounselor.value ? '辅导员' : ({ ADMIN: '管理员', TEACHER: '教师', STUDENT: '学生' }[role] || '用户'))
const roleTag = computed(() => ({ ADMIN: 'danger', TEACHER: 'warning', STUDENT: 'success' }[role] || 'info'))
const currentTitle = computed(() => route.meta?.title || '教务')

const STUDENT_MENUS = [
  { type: 'label', title: '学习' },
  { path: '/home', title: '首页', icon: 'HomeFilled' },
  { path: '/courses', title: '课程与选课', icon: 'Notebook' },
  { path: '/schedule', title: '我的课表', icon: 'Calendar' },
  { path: '/scores', title: '成绩与绩点', icon: 'DataLine' },
  { path: '/academic', title: '学业进度', icon: 'Guide' },
  { path: '/exams', title: '考试与请假', icon: 'Calendar' },
  { path: '/attendance', title: '我的出勤', icon: 'Clock' },
  { path: '/ai', title: '智能助手', icon: 'MagicStick' },
  { type: 'label', title: '服务' },
  { path: '/notices', title: '公告通知', icon: 'Bell' }
]
const TEACHER_MENUS = [
  { type: 'label', title: '工作台' },
  { path: '/home', title: '首页', icon: 'HomeFilled' },
  { path: '/teacher/dashboard', title: '成绩看板', icon: 'DataAnalysis' },
  { path: '/approvals', title: '审批中心', icon: 'Checked' },
  { path: '/schedule', title: '授课课表', icon: 'Calendar' },
  { path: '/teacher/score-entry', title: '成绩录入', icon: 'EditPen' },
  { path: '/teacher/attendance', title: '考勤管理', icon: 'Clock' },
  { path: '/warning', title: '学业预警', icon: 'Warning' },
  { type: 'label', title: '信息' },
  { path: '/notices', title: '公告通知', icon: 'Bell' }
]
const ADMIN_MENUS = [
  { type: 'label', title: '管理' },
  { path: '/home', title: '首页', icon: 'HomeFilled' },
  { path: '/admin/dashboard', title: '数据看板', icon: 'DataAnalysis' },
  { path: '/approvals', title: '教务处审批', icon: 'Checked' },
  { path: '/exams', title: '考务发布', icon: 'Calendar' },
  { path: '/admin/basic', title: '基础数据', icon: 'Grid' },
  { path: '/schedule', title: '全部课表', icon: 'Calendar' },
  { path: '/warning', title: '学业预警', icon: 'Warning' },
  { path: '/ai', title: '智能助手', icon: 'MagicStick' },
  { type: 'label', title: '系统' },
  { path: '/admin/kb', title: '知识库管理', icon: 'Reading' },
  { path: '/admin/ai-logs', title: 'AI 统计与日志', icon: 'MagicStick' },
  { path: '/admin/logs', title: '操作日志', icon: 'Document' },
  { path: '/notices', title: '公告通知', icon: 'Bell' }
]
const menus = computed(() =>
  role === ROLE.ADMIN ? ADMIN_MENUS : role === ROLE.TEACHER ? TEACHER_MENUS : STUDENT_MENUS)
const moreVisible = ref(false)
const menuLinks = computed(() => menus.value.filter(item => item.path))
const mobileItems = computed(() => {
  if (role === ROLE.STUDENT) {
    return ['/home', '/courses', '/ai', '/scores'].map(path => menuLinks.value.find(item => item.path === path)).filter(Boolean)
  }
  return menuLinks.value.length > 5 ? menuLinks.value.slice(0, 4) : menuLinks.value
})
const extraItems = computed(() => menuLinks.value.filter(item => !mobileItems.value.some(pinned => pinned.path === item.path)))
const shortLabels = {
  '/courses': '选课', '/scores': '成绩', '/ai': '助手', '/notices': '公告', '/academic': '学业',
  '/approvals': '审批', '/admin/dashboard': '看板', '/admin/basic': '数据',
  '/schedule': '课表', '/teacher/attendance': '考勤', '/attendance': '出勤',
  '/teacher/dashboard': '看板', '/admin/logs': '日志', '/admin/ai-logs': 'AI 日志',
  '/admin/kb': '知识库',
  '/warning': '预警', '/profile': '我的'
}

function onUserCommand(command) {
  if (command === 'profile') router.push('/profile')
  else if (command === 'logout') logout()
}

function logout() {
  clearAuth()
  router.push('/login')
}
</script>

<style scoped>
.layout { height: 100%; }
.mobile-nav, .mobile-title { display: none; }
.extra-nav { display: grid; gap: 4px; }
.extra-nav a { display: flex; align-items: center; gap: 12px; padding: 12px; color: var(--sc-text); }
.aside {
  width: 220px !important; height: 100dvh; display: flex; flex-direction: column;
  padding: 28px 16px 20px; background: var(--sc-surface); color: var(--sc-text); border-right: 1px solid var(--sc-border);
}
.brand { display: flex; align-items: center; gap: 12px; padding: 0 4px 28px; border-bottom: 1px solid var(--sc-border); }
.brand-mark { display: grid; place-items: center; width: 40px; height: 40px; border-radius: 10px; background: var(--sc-primary); color: var(--sc-surface); font-size: 24px; }
.brand-text, .ai-mini div { display: grid; gap: 4px; }
.brand-text b { font-size: 18px; letter-spacing: .04em; }
.brand-text span { font-size: 10px; letter-spacing: .18em; color: var(--sc-muted); }
.side-nav { display: flex; flex-direction: column; gap: 4px; overflow-y: auto; padding: 4px; margin-inline: -4px; }
.nav-label { padding: 22px 12px 6px; color: var(--sc-faint); font-size: 12px; }
.nav-item { display: flex; align-items: center; gap: 12px; color: var(--sc-regular); padding: 12px; border-radius: 7px; font-size: 14px; }
.nav-icon { font-size: 18px; }
.nav-item:hover, .ai-mini:hover { background: var(--sc-surface-2); }
.nav-item.active { background: var(--sc-primary-soft); color: var(--sc-primary); font-weight: 650; }
.nav-item.active::after { content: ''; height: 6px; width: 6px; border-radius: 50%; background: currentColor; margin-left: auto; }
.aside :focus-visible { outline-color: var(--sc-primary); }
.side-foot { margin-top: auto; padding-top: 20px; display: grid; gap: 12px; }
.semester-chip { display: flex; align-items: center; gap: 8px; color: var(--sc-muted); font-size: 12px; padding-left: 4px; }
.ai-mini { display: flex; align-items: center; gap: 10px; padding: 14px 10px; border: 1px solid var(--sc-border); border-radius: 8px; }
.ai-mini > .el-icon { color: var(--sc-primary); }
.ai-mini b { font-size: 14px; }
.ai-mini span { font-size: 12px; color: var(--sc-muted); }
.ai-mini .arrow { margin-left: auto; }
.content-width { width: 100%; max-width: 1540px; margin-inline: auto; }
.header {
  height: 68px; display: flex; align-items: center; justify-content: space-between;
  padding: 0 30px; background: var(--sc-surface);
  border-bottom: 1px solid var(--sc-border);
  position: sticky; top: 0; z-index: 20;
}
.crumb { display: flex; align-items: center; gap: 8px; color: var(--sc-muted); font-size: 12px; }
.crumb b { color: var(--sc-text); font-weight: 600; }
.crumb .sep { color: var(--sc-faint); }
.user-box { display: flex; align-items: center; gap: 10px; }
.user-trigger {
  display: flex; align-items: center; gap: 8px;
  cursor: pointer; outline: none; border-radius: 999px; padding: 2px 4px;
  transition: background .15s ease;
}
.user-trigger:hover, .user-trigger:focus-visible { background: var(--sc-primary-soft); }
.avatar {
  width: 32px; height: 32px; border-radius: 50%;
  background: var(--sc-primary); color: #fffdf8;
  display: grid; place-items: center; font-size: 12px; font-weight: 600;
}
.uname { color: var(--sc-text); font-size: 12.5px; font-weight: 600; }
.main {
  padding: 24px clamp(20px, 2.3vw, 48px) 36px; overflow-y: auto;
  background: transparent;
}
@media (max-width: 980px) {
  .aside { width: 140px !important; padding: 18px 10px; }
  .brand { padding: 2px 10px 20px; }
  .brand-text, .side-foot { display: none; }
  .brand { justify-content: center; }
  .nav-item { gap: 8px; padding: 11px 8px; }

  .header { padding: 0 16px; }
  .main { padding: 18px 16px 36px; }

}
@media (max-width: 760px) {
  .layout { height: 100dvh; }
  .aside { display: none; }
  .crumb { display: none; }
  .mobile-title { display: block; font-family: var(--sc-font-serif); font-size: 16px; }
  .header { height: 54px; gap: 8px; padding: 0 14px; }
  .user-box { gap: 6px; }
  .uname { display: none; }
  .avatar { width: 28px; height: 28px; font-size: 11px; }
  .logout-link { display: none; }
  .main { padding: 12px 12px calc(72px + env(safe-area-inset-bottom)); }
  .mobile-nav {
    position: fixed; bottom: 0; inset-inline: 0; z-index: 35; display: flex;
    background: var(--sc-surface); border-top: 1px solid var(--sc-border);
    padding: 2px 4px env(safe-area-inset-bottom);
  }
  .mobile-nav a, .mobile-nav button {
    flex: 1; min-height: 54px; display: flex; flex-direction: column; gap: 4px;
    justify-content: center; align-items: center; color: var(--sc-muted);
    border: 0; border-top: 2px solid transparent; background: transparent;
    font: inherit; font-size: 12px; text-decoration: none;
  }
  .mobile-nav .current { color: var(--sc-primary); border-top-color: var(--sc-primary); font-weight: 650; }
}
</style>
