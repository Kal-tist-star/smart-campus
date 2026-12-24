// 后端接口封装:axios 实例 + 统一响应处理 + 各业务 API
import axios from 'axios'
import { ElMessage } from 'element-plus'
import { getToken, clearAuth } from '../utils/auth'

const request = axios.create({ baseURL: '/api', timeout: 180000 })

request.interceptors.request.use((config) => {
  const token = getToken()
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
})

request.interceptors.response.use(
  (resp) => {
    const body = resp.data
    if (body && body.code !== undefined && body.code !== 200) {
      if (resp.config.url !== '/auth/login') ElMessage.error(body.message || '请求失败')
      return Promise.reject(Object.assign(new Error(body.message), { response: resp, businessCode: body.code }))
    }
    return body && body.code !== undefined ? body.data : body
  },
  (err) => {
    const status = err.response?.status
    // 登录接口的 401 是「凭据错误」而不是「令牌过期」:直接展示后端文案,不清凭证不跳转
    if ((err.config?.url || '').includes('/auth/login')) {
      return Promise.reject(err)
    }
    if (status === 401) {
      ElMessage.error('登录已过期,请重新登录')
      clearAuth()
      window.location.hash = '#/login'
    } else if (status === 403) {
      // T-1.9：403 已区分成「越权/角色不足」等具体语义，优先展示后端文案（如「无权访问他人会话」）
      ElMessage.error(err.response?.data?.message || '无权限访问')
    } else if (!err.config?.inlineError) {
      ElMessage.error(err.response?.data?.message || err.message || '网络错误')
    }
    return Promise.reject(err)
  }
)

// ---------- 认证与用户 ----------
export const login = (username, password) => request.post('/auth/login', { username, password })
export const userInfo = () => request.get('/user/info')

// 个人信息与密码（任务7）：三端通用
export const userApi = {
  profile: () => request.get('/user/profile'),
  updateProfile: (data) => request.put('/user/profile', data),
  changePassword: (data) => request.put('/user/password', data)
}

// ---------- 基础信息通用 CRUD ----------
function crud(prefix) {
  return {
    page: (params) => request.get(`/${prefix}/page`, { params }),
    list: () => request.get(`/${prefix}/list`),
    save: (data) => request.post(`/${prefix}`, data),
    update: (data) => request.put(`/${prefix}`, data),
    remove: (id) => request.delete(`/${prefix}/${id}`)
  }
}
export const departmentApi = crud('department')
export const majorApi = crud('major')
export const clazzApi = crud('clazz')
export const studentApi = {
  ...crud('student'),
  me: () => request.get('/student/me'),
  exportAll: () => request.get('/student/export', { responseType: 'blob' }).then(blob => {
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = '学生名单.xlsx'
    a.click()
    URL.revokeObjectURL(url)
  })
}
export const teacherApi = crud('teacher')
export const courseApi = {
  ...crud('course'),
  byId: id => request.get(`/course/${id}`),
  mine: () => request.get('/course/mine')
}

export const scheduleApi = {
  mine: (semester) => request.get('/course/schedule/mine', { params: semester ? { semester } : {} })
}
export const noticeApi = crud('notice')

// ---------- 选课与成绩 ----------
export const selectionApi = {
  plan: (targetId, freeSlot) => request.get('/selection/plan', { params: { targetId, freeSlot } }),
  select: (studentId, courseId) =>
    request.post('/selection/select', null, { params: { studentId, courseId } }),
  drop: (studentId, courseId) =>
    request.post('/selection/drop', null, { params: { studentId, courseId } }),
  list: (studentId) => request.get('/selection/list', { params: { studentId } }),
  score: (data) => request.post('/selection/score', data),
  gpa: (studentId) => request.get('/selection/gpa', { params: { studentId } }),
  byCourse: (courseId) => request.get('/selection/by-course', { params: { courseId } }),
  exportScore: (courseId) => request.get('/selection/export/score', {
    params: { courseId },
    responseType: 'blob'
  }).then(blob => {
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `成绩单_${courseId}.xlsx`
    a.click()
    URL.revokeObjectURL(url)
  })
}

// 成绩分析（任务#7）：按课程聚合 score
export const scoreApi = {
  stats: (courseId) => request.get(`/score/stats/${courseId}`)
}

// ---------- 看板 ----------
export const dashboardApi = {
  summary: () => request.get('/dashboard/summary'),
  teacher: () => request.get('/dashboard/teacher')
}

// ---------- 日志 ----------
export const logApi = {
  page: (params) => request.get('/log/page', { params })
}

// ---------- AI ----------
export const aiApi = {
  // day=周几&time=时段，均可省略
  recommendations: (params) => request.get('/ai/course-recommendations', { params }),
  chat: (message, conversationId) => request.post('/ai/chat', { message, conversationId }),
  unified: (message, conversationId) => request.post('/ai/chat/unified', { message, conversationId }),
  chatFunc: (message, conversationId) => request.post('/ai/chat/func', { message, conversationId }),
  courseOptions: (data) => request.post('/ai/course-options', data),
  conversations: () => request.get('/ai/conversations'),
  createConversation: () => request.post('/ai/conversations'),
  messages: (id) => request.get(`/ai/conversations/${id}/messages`),
  renameConversation: (id, title) => request.patch(`/ai/conversations/${id}`, { title }),
  deleteConversation: (id) => request.delete(`/ai/conversations/${id}`),
  suggestions: () => request.get('/ai/suggestions'),
  kbStatus: () => request.get('/ai/kb/status'),
  kbRebuild: () => request.post('/ai/kb/rebuild'),
  // 知识库文档管理（任务#4）：上传 pdf/docx/txt/md
  kbUpload: (formData) => request.post('/ai/kb/upload', formData, { timeout: 300000 }),
  kbDocuments: () => request.get('/ai/kb/documents'),
  // 对话满意度（任务#14）
  rate: (logId, rating) => request.post('/ai/rate', { logId, rating }),
  ratingStats: () => request.get('/ai/rating-stats'),
  logsMine: (limit = 20) => request.get('/ai/logs/mine', { params: { limit } }),
  event: id => request.get('/ai/logs/' + id),
  logs: (limit = 100) => request.get('/ai/logs', { params: { limit } }),
  stats: () => request.get('/ai/stats')
}

// ---------- 审批 ----------
export const examApi = {
  mine: () => request.get('/exams/mine'),
  impact: (startDate, endDate) => request.post('/leave/impact', { startDate, endDate }),
  check: (rows, publish) => request.post(publish ? '/exams/publish' : '/exams/check', rows)
}

export const approvalApi = {
  submit: (data) => request.post('/approvals', data),
  preview: (data) => request.post('/approvals/preview', data),
  mine: (status) => request.get('/approvals/mine', { params: status ? { status } : {} }),
  detail: (id) => request.get(`/approvals/${id}`),
  cancel: (id) => request.post(`/approvals/${id}/cancel`),
  pending: () => request.get('/approvals/pending'),
  history: () => request.get('/approvals/history'),
  approve: (id, comment) => request.post(`/approvals/${id}/approve`, { comment }),
  reject: (id, comment) => request.post(`/approvals/${id}/reject`, { comment }),
  all: () => request.get('/approvals/all'),
  // AI 生成申请理由（任务#11），type: WITHDRAW | LEAVE | SUPPLEMENT
  generateReason: (data) => request.post('/approvals/generate-reason', data),
  // AI 审批摘要（任务#12）
  aiSummary: (requestId) => request.get(`/approvals/ai-summary/${requestId}`)
}

// ---------- 阶段 D：毕业进度、挂科补救、通识补选 ----------
export const academicApi = {
  progress: () => request.get('/academic/progress/me'),
  trace: (code) => request.get('/academic/progress/trace', { params: { code } }),
  remedies: () => request.get('/academic/remedies', { inlineError: true }),
  general: () => request.get('/general-elective/me'),
  select: (data) => request.post('/general-elective/select', data),
  plans: () => request.get('/academic/plans'),
  checkPlan: (id) => request.post(`/academic/plans/${id}/check`),
  publishPlan: (id) => request.post(`/academic/plans/${id}/publish`),
  cancelCourse: (data) => request.post('/general-elective/cancel', data)
}

// ---------- 通知 ----------
export const notificationApi = {
  list: (unreadOnly = false) => request.get('/notifications', { params: { unreadOnly } }),
  unreadCount: () => request.get('/notifications/unread-count'),
  read: (id) => request.post(`/notifications/${id}/read`),
  readAll: () => request.post('/notifications/read-all')
}

// ---------- 考勤 ----------
export const attendanceApi = {
  sign: (data) => request.post('/attendance/sign', data),
  byCourse: (courseId, date, section) => request.get('/attendance/course', { params: { courseId, date, section } }),
  mine: (courseId) => request.get('/attendance/mine', { params: courseId ? { courseId } : {} }),
  stats: (courseId) => request.get('/attendance/stats', { params: { courseId } })
}

// ---------- 学业预警 ----------
export const warningApi = {
  list: (semester) => request.get('/warning/list', { params: semester ? { semester } : {} }),
  check: () => request.post('/warning/check')
}

export default request
