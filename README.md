<div align="center">

# Smart Campus · 智慧校园服务平台

**让教务信息可查询，让业务申请可办理，让 AI 操作有边界、可追溯。**

面向高校教务场景的 AI 辅助开发毕业设计作品展示版  
Vue 3 · Spring Boot 3 · MySQL 8 · Redis · RAG · Function Calling

[查看真实界面](#界面展示) · [核心业务场景](#典型场景) · [系统架构](#技术架构) · [本地运行](#本地运行) · [验证与边界](#验证与边界)

</div>

> **演示与隐私说明：** 本项目所有账号、课程记录和教学制度示例均为虚构或通用规则，不连接实际学校、不是学校正式系统。项目采用 AI 编程工具辅助开发，围绕需求设计、功能验证与产品迭代整理展示，不作为生产部署方案。

## 界面展示

> 以下为 2026-12-24 在 [GitHub Actions](https://github.com/Kal-tist-star/smart-campus/actions/runs/51575708263) 启动真实 Spring Boot + MySQL/Redis + Vue 页面后截取的图。所有内容均为仓库独立合成样例，未调用真实模型。

![学生学习工作台：课表、学分、绩点、通知和 AI 快捷入口](docs/showcase/02-student-workbench.webp)

<table>
  <tr>
    <td align="center"><a href="docs/showcase/04-ai-assistant.webp"><img src="docs/showcase/04-ai-assistant.webp" width="420" alt="教务智能助手：问答、办事、申请入口"></a><br/><b>AI 智能助手 · 问答 / 办事 / 申请</b></td>
    <td align="center"><a href="docs/showcase/03-grades.webp"><img src="docs/showcase/03-grades.webp" width="420" alt="虚构学生成绩及绩点页面"></a><br/><b>个人教务 · 成绩与 GPA</b></td>
  </tr>
  <tr>
    <td align="center"><a href="docs/showcase/01-login.webp"><img src="docs/showcase/01-login.webp" width="420" alt="四种虚构演示身份的登录页"></a><br/><b>登录 · 四类演示身份</b></td>
    <td align="center"><a href="docs/showcase/05-admin-dashboard.webp"><img src="docs/showcase/05-admin-dashboard.webp" width="420" alt="管理员看板：账号、课程和模拟成绩统计"></a><br/><b>管理端 · 运营与数据看板</b></td>
  </tr>
</table>

[截图复现与具体检查结果](docs/showcase/README.md)

## 典型场景

| 角色 / 场景 | 功能与产品价值 |
|---|---|
| **学生 · 找到信息** | 首页集中课表、学分、成绩/GPA、申请状态；支持选退课、出勤、公告、学业进度。 |
| **学生 · AI 问答** | 按制度知识与办事意图区分问答、工具调用；合格知识片段参与回答，匹配不足时不伪造引用来源。 |
| **学生 · 业务申请** | 自然语言发起查询或申请；模型提出候选动作，服务端校验参数、身份和状态，写操作走确认与审批。 |
| **教师 / 辅导员 · 教学管理** | 课程成绩、考勤、范围内申请审批与学业预警；审批结果及前后状态可追踪。 |
| **管理员 · 运营与治理** | 基础资料、公告、知识库、操作审计、AI 调用统计与趋势看板。 |

### 为什么 AI 不直接改教务数据？

以“查询我的绩点”和“申请退课”为例，同样是自然语言输入，系统区分只读查询与有副作用的动作。

```mermaid
flowchart LR
    U["用户输入"] --> I["意图与工具选择"]
    I --> R["制度问答"]
    I --> C["业务工具"]
    R --> K["检索合格知识片段"]
    K --> Q["响应 / 无证据提醒"]
    C --> G["身份、参数、资源归属校验"]
    G --> W{"存在写操作？"}
    W -->|否| RD["读取本人数据"]
    W -->|是| P["用户确认"]
    P --> A["按规则审批"]
    A --> X["最终校验并执行"]
    RD --> L["结果 / 审计"]
    X --> L
```

- **身份边界：** 业务主体来自服务端登录态（JWT），不能用模型生成的学号替换真实登录人；服务端还校验实体所有权。
- **知识边界：** 本地 Ollama / Qwen3 与 bge-m3；MySQL 存储嵌入，余弦相似度检索，合格证据才交给模型。
- **动作边界：** 工具需预先登记；写操作确认、审批后再次校验，保留日志与执行前后状态。此流程是产品与代码设计，并不代表真实模型任务正确率。
- **网络边界：** 默认本地模型；可选 DeepSeek 仅用于制度类问题的设计，公开展示版没有云端密钥。

更多：[系统设计](docs/design.md)

## 技术架构

```mermaid
flowchart LR
    U["学生 / 教师 / 管理员"] --> V["Vue 3 · Element Plus"]
    V --> S["Spring Boot · REST API"]
    S --> A["JWT / RBAC / 资源归属检查"]
    A --> B["教务业务与审批"]
    A --> C["CampusAssistant"]
    C --> R["知识检索：bge-m3 + 余弦相似度"]
    C --> T["工具调用：参数校验 / 确认 / 审批"]
    C --> L["Ollama · Qwen3"]
    C -. 可选制度问答 .-> E["DeepSeek API"]
    B --> M[("MySQL")]
    R --> M
    T --> B
    S --> X[("Redis")]
```

- 前端：Vue 3、Vite、Element Plus、ECharts。
- 后端：JDK 17、Spring Boot 3.2、Spring Security、MyBatis-Plus。
- 存储：MySQL 8、Redis；AI 使用 Ollama / Qwen3、bge-m3、可选 DeepSeek。

## 本地运行

需要 JDK 17、Maven 3.9+、Node.js 20+、Docker Compose。运行 AI 功能还需本机 Ollama。

1. 参考 [.env.example](.env.example)，生成新的随机 `DB_PASSWORD` 和至少 32 字节随机 `JWT_SECRET`，不要提交到 Git；Java 进程需要独立导出相同环境变量。
2. 根目录运行 `docker compose -f compose.yaml -f docs/showcase/compose.capture.yaml up -d`，从 SQL 初始化一个独立虚构演示库；额外配置固定 MySQL 客户端 UTF-8 编码，避免部分中文初始化数据乱码。默认仅绑定回环地址 13306 和 16379；**不要在任何真实数据库执行仓库内 SQL 脚本。**
3. 后端：进入 `backend`，运行 `mvn spring-boot:run`，接口文档 http://127.0.0.1:8080/swagger-ui/index.html 。
4. 前端：进入 `frontend`，依次运行 `npm ci`、`npm run dev`，打开 http://127.0.0.1:5173/ 。
5. 在登录页选择学生、教师、辅导员或管理员演示身份再登录。演示账号是 `9000001`、`t1001`、`t2001`、`admin`，统一演示密码为 `CampusDemo!2026`。**仅适用于新建隔离演示库，不可用于真实服务或公网部署。**
6. 可选 AI：在本机运行 `ollama pull qwen3:4b`、`ollama pull bge-m3` 并启动 Ollama。无需 API Key 即可浏览业务页面。若明确授权使用外部模型，可根据 [application.yml](backend/src/main/resources/application.yml) 配置 `AI_PROVIDER=deepseek` 和 `DEEPSEEK_API_KEY`，禁止提交真实密钥。

## 验证与边界

| 验证项目 | 已有证据（公开作品版） |
|---|---|
| 后端自动测试 | Windows 隔离环境下 40 套、333 项全部通过；失败、错误、跳过均为 0（并非全部是 AI 专项测试） |
| 数据与构建 | 17 个 SQL 顺序导入、55 个表及视图；后端 JAR、前端 Vite 构建成功 |
| 身份与权限 | 4 类虚构角色登录成功；本人档案与 GPA 查询成功；跨学生 GPA 请求返回 HTTP 403 |
| 真实浏览器验收 | GitHub Actions 新隔离容器中，前后端构建成功；6 项真实 UI / API 检查通过，5 张真实页面截图；未重跑 333 项后端测试。 |
| 未验证 | 真实 LLM 的回答准确率、生产级负载、完整安全审计；不将合成样例当作业务实绩 |

仓库只保留经过整理的公开代码与合成样例，未上传原项目历史、私有数据、论文交接资料、密钥或未确认授权的插图。真实上线需独立安全审查，具体制度由学校正式发布。

- [系统设计与取舍](docs/design.md)
- [验证记录与复现](docs/verification.md)
