import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import './styles/paper.css'
import * as Icons from '@element-plus/icons-vue'
import App from './App.vue'
import router from './router'

const app = createApp(App)
for (const [name, comp] of Object.entries(Icons)) app.component(name, comp)
app.use(ElementPlus, { locale: zhCn })
app.use(router)
// 等待服务端学期，失败明确告知用户且禁止用旧学期提交业务。
import { loadSemester } from './utils/semester'
loadSemester().then(() => app.mount('#app')).catch(() => {
  const root = document.getElementById('app')
  const panel = document.createElement('main')
  panel.setAttribute('role', 'alert')
  panel.style.cssText = 'max-width:460px;margin:12vh auto;padding:28px;background:#fffaf0;border:1px solid #ded5c4;border-radius:12px'
  const heading = document.createElement('h1')
  heading.textContent = '暂时无法连接教务服务'
  const detail = document.createElement('p')
  detail.textContent = '当前学期未能核实。请确认服务已启动，或稍后重试。'
  const retry = document.createElement('button')
  retry.textContent = '重新连接'
  retry.addEventListener('click', () => location.reload())
  panel.append(heading, detail, retry)
  root.replaceChildren(panel)
})
