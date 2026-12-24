# 公开作品版 · 验证记录

验证日期：2026-12-24。环境为 Windows、JDK 17、MySQL 8.0.41、隔离 Redis 进程与 Vue/Vite。所有数据均为本仓库独立生成的虚构示例；不使用原项目数据库或云端模型密钥。

| 检查 | 本次结果 |
|---|---|
| 后端自动测试：Maven | 40 套测试，333 项全部通过；失败 0、错误 0、跳过 0 |
| 后端 Spring Boot JAR | 离线打包成功 |
| 前端 Vite 生产构建 | 成功；存在大型 chunk 提示 |
| 新 MySQL 演示库 | 17 个 SQL 文件依序导入成功，55 个表及视图 |
| 新演示数据 | 4 个登录账号、51 个虚构学生档案 |
| Spring Boot 真启动 | 使用隔离 MySQL / Redis，不连接原库 |
| 登录 | 学生、任课教师、辅导员、管理员四个虚构角色通过 |
| 个人业务 | 本人学生档案与 GPA 查询成功 |
| 权限 | 学生跨身份 GPA 读取返回 HTTP 403 |
| 前端预览入口 | HTTP 200 |

自动化测试覆盖项目各业务模块，包括 MockMvc、真实 SecurityConfig/JWT 安全链与 mock 依赖；不能将 333 项全部称为 AI 专项测试。

独立 MySQL/Redis 进程与 Vite 服务均绑定回环地址，测试完成后已停止，不需要遗留运行服务。未直接在 Docker Compose 中跑容器（本机未安装 Docker）；同序列 SQL 已通过独立 MySQL 导入验证。前端本次使用已安装的锁定依赖进行构建；全新离线 npm ci 因缓存缺少依赖未通过，需有网络或完整缓存。没有对新公开版运行真实 LLM、浏览器全流程或生产级负载/安全审计。

## 复现

1. 依 README 启动全新隔离演示库、后端与前端。
2. JDK 17 / Maven：backend 目录运行 `mvn test`。
3. Node.js / npm：frontend 目录运行 `npm ci` 和 `npm run build`。
4. 在运行环境中使用本地 Swagger 或前端，分别登录各个虚构角色。学生账号请求 `GET /api/student/me`，使用返回的学生编号查询 `GET /api/selection/gpa?studentId=<本人编号>`，再查询其他编号；预期前者成功、后者被拒绝。不要向真实学校系统发出测试请求。

## 后续真实浏览器验收 · 2026-12-24

GitHub Actions 在新隔离 Compose 环境完成实际前后端构建、启动、学生和管理员登录、学生成绩界面、AI 助手入口与看板渲染，以及本人 GPA HTTP 200 / 另一虚构学生 GPA HTTP 403 的复测。此轮 6 项检查通过，未重跑历史 333 项 Maven 测试，也未调用真实大模型。见 [真实截图与验证复现](showcase/README.md) 和 [成功的 CI](https://github.com/Kal-tist-star/smart-campus/actions/runs/51575708263)。
