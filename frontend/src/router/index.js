import { createRouter, createWebHashHistory } from 'vue-router'
import { getToken, getRole } from '../utils/auth'

const routes = [
  { path: '/login', component: () => import('../views/Login.vue') },
  {
    path: '/',
    component: () => import('../layout/MainLayout.vue'),
    redirect: '/home',
    children: [
      { path: 'home', component: () => import('../views/Home.vue'), meta: { title: '首页' } },
      { path: 'exams', component: () => import('../views/ExamCenter.vue'), meta: { title: '考试与请假', roles: ['STUDENT', 'ADMIN'] } },
      // 学生
      { path: 'courses', component: () => import('../views/student/CourseSelect.vue'), meta: { title: '课程与选课', roles: ['STUDENT', 'ADMIN'] } },
      { path: 'scores', component: () => import('../views/student/MyScore.vue'), meta: { title: '成绩与绩点', roles: ['STUDENT', 'ADMIN'] } },
      { path: 'academic', component: () => import('../views/student/AcademicProgress.vue'), meta: { title: '学业进度', roles: ['STUDENT', 'ADMIN'] } },
      { path: 'attendance', component: () => import('../views/student/Attendance.vue'), meta: { title: '我的出勤', roles: ['STUDENT', 'ADMIN'] } },
      { path: 'ai', component: () => import('../views/student/AiChat.vue'), meta: { title: '智能助手', roles: ['STUDENT', 'ADMIN'] } },
      { path: 'notices', component: () => import('../views/NoticeList.vue'), meta: { title: '公告通知' } },
      // 教师
      { path: 'teacher/dashboard', component: () => import('../views/teacher/Dashboard.vue'), meta: { title: '成绩看板', roles: ['TEACHER', 'ADMIN'] } },
      { path: 'teacher/score-entry', component: () => import('../views/teacher/ScoreEntry.vue'), meta: { title: '成绩录入', roles: ['TEACHER', 'ADMIN'] } },
      { path: 'teacher/attendance', component: () => import('../views/teacher/Attendance.vue'), meta: { title: '考勤管理', roles: ['TEACHER', 'ADMIN'] } },
      { path: 'approvals', component: () => import('../views/teacher/ApprovalCenter.vue'), meta: { title: '审批中心', roles: ['TEACHER', 'ADMIN'] } },
      { path: 'warning', component: () => import('../views/Warning.vue'), meta: { title: '学业预警', roles: ['TEACHER', 'ADMIN'] } },
      // 通用
      { path: 'profile', component: () => import('../views/Profile.vue'), meta: { title: '个人信息' } },
      // 管理员
      { path: 'admin/dashboard', component: () => import('../views/admin/Dashboard.vue'), meta: { title: '数据看板', roles: ['ADMIN'] } },
      { path: 'admin/basic', component: () => import('../views/admin/BasicData.vue'), meta: { title: '基础数据管理', roles: ['ADMIN'] } },
      { path: 'admin/ai-logs', component: () => import('../views/admin/AiLogs.vue'), meta: { title: 'AI 统计与日志', roles: ['ADMIN'] } },
      { path: 'admin/kb', component: () => import('../views/admin/KbManage.vue'), meta: { title: '知识库管理', roles: ['ADMIN'] } },
      { path: 'admin/logs', component: () => import('../views/admin/OperationLog.vue'), meta: { title: '操作日志', roles: ['ADMIN'] } },
      { path: 'schedule', component: () => import('../views/Schedule.vue'), meta: { title: '课表', roles: ['STUDENT', 'TEACHER', 'ADMIN'] } }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/home' }
]

const router = createRouter({
  history: createWebHashHistory(),
  routes
})

router.beforeEach((to) => {
  if (to.path === '/login') return true
  if (!getToken()) return '/login'
  const roles = to.meta?.roles
  if (roles && !roles.includes(getRole())) return '/home'
  return true
})

export default router
