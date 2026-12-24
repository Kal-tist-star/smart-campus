// 当前登录学生档案(学号→student 记录),供选课/成绩页面使用
import { ref } from 'vue'
import { studentApi } from '../api'
import { getUsername, getRole, ROLE } from '../utils/auth'

const cache = ref(null)
let cacheUsername = null

export function useSelfStudent() {
  async function load() {
    if (getRole() === ROLE.ADMIN) return null
    const username = getUsername()
    // 缓存必须绑定当前登录人，否则退出后换账号会读到上一个学生的档案
    if (cache.value && cacheUsername === username) return cache.value
    const stu = await studentApi.me()
    cache.value = stu || null
    cacheUsername = username
    return stu
  }
  return { load }
}
