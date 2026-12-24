# Smart Campus · 智慧校园服务平台

面向高校教务业务的 AI 辅助开发毕业设计作品展示版。前后端分离，结合常规业务系统、校园知识检索、自然语言办事与审批机制。所有演示记录均为虚构或通用规则，**不连接实际学校，不代表学校正式制度，不是生产部署方案**。

## 核心能力

- 学生：选退课、课表、成绩/绩点、公告、考勤、AI 助手、个人申请。
- 教师/辅导员：课程、成绩、考勤、相关审批；管理员：基础数据、公告、审计与配置。
- AI FAQ：本地 Ollama / Qwen3 与 bge-m3；MySQL 存储嵌入向量，余弦相似度检索，合格知识片段才提供给模型。
- 自然语言工具调用：从已登记的工具及参数中选择，个人身份取自登录态；读取本人的业务数据，写操作先确认再依审批规则执行，保留日志与执行前后状态。
- 云端模式为可选项，默认纯本地；代码意图是把个人数据/办事保留于本地、制度类问题可选择 DeepSeek。公开展示版没有配置任何云端密钥。

## 架构

```mermaid
flowchart LR
    U[学生 / 教师 / 管理员] --> V[Vue 3 · Element Plus]
    V --> S[Spring Boot · REST API]
    S --> A[JWT / RBAC / 资源归属检查]
    A --> B[教务业务与审批]
    A --> C[CampusAssistant]
    C --> R[知识检索：bge-m3 + 余弦相似度]
    C --> T[工具调用：参数校验 / 确认 / 审批]
    C --> L[Ollama · Qwen3]
    C -. 可选制度问答 .-> E[DeepSeek API]
    B --> M[(MySQL)]
    T --> B
    R --> M
    S --> X[(Redis)]
```

技术栈：JDK 17、Spring Boot 3.2、Spring Security、MyBatis-Plus、MySQL 8、Redis；Vue 3、Vite、Element Plus、ECharts。

## 如何运行（仅隔离的本地演示环境）

需要 JDK 17 / Maven 3.9+ / Node.js 20+ / Docker Compose；运行 AI 功能还需本机 Ollama。

1. 配置环境变量 `DB_PASSWORD` 为新生成的随机密码，`JWT_SECRET` 为至少 32 UTF-8 字节的随机字符串；不要提交到 Git。Compose 可读取 `.env`（参考 `.env.example`），Java 进程也需独立导出相同变量。 
2. `docker compose up -d`，示例库及合成演示种子由初始化脚本导入。默认只绑定环回地址 13306 / 16379；**务必使用新隔离演示库**，不要执行历史 SQL 脚本到真实数据库。首次初始化耗时取决于容器镜像下载和启动。
3. 可选：运行 `ollama pull qwen3:4b`、`ollama pull bge-m3` 并启动 Ollama。此路径不要求外部 API Key；本次公开版验证未重跑真实模型。
4. 后端：在 `backend` 中运行 `mvn spring-boot:run`（保留上面的环境变量）；访问 http://127.0.0.1:8080/swagger-ui/index.html 查看接口。
5. 前端：在 `frontend` 中运行 `npm ci`、`npm run dev`，打开 http://127.0.0.1:5173/。
6. 本仓库专用虚构演示账号（非真实用户）：学生 `9000001`、教师 `t1001`、辅导员 `t2001`、管理员 `admin`，演示密码统一为 `CampusDemo!2026`。登录页可快速选择角色。这组密码只适用于隔离演示库，**不得用于真实服务或开放公网访问**。

默认环境变量可参阅 `backend/src/main/resources/application.yml`。可选设置 `AI_PROVIDER=deepseek` 和 `DEEPSEEK_API_KEY`，仅在明确同意使用外部模型时开启。无需外部模型即可浏览业务页面。

## 验证与限制

- 后端自动测试：`cd backend && mvn test`
- 前端生产构建：`cd frontend && npm ci && npm run build`
- 本版发布前移除原项目 Git 历史、论文与交接资料、私有运行数据、日志、凭据和未确认授权的插图；保留代码、自动测试、演示数据库结构及重新生成的演示身份。
- 这是本地作品展示，非正式校园系统；模型输出可能有误，关键业务以服务端校验/审批为准。涉及用户真实数据或上线时还需要独立安全审查。

发布前在 Windows 本地全新隔离环境实测：**333 项后端自动测试全部通过**、Vite 构建成功；MySQL 8 导入 17 个脚本（55 张表/视图），四类虚构角色登录成功，本人档案及 GPA 查询成功，跨学生 GPA 查询返回 HTTP 403，前端入口 HTTP 200。没有调用真实模型。

更多：[系统设计](docs/design.md) · [验证记录与复现](docs/verification.md)。
