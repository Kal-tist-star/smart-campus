# Smart Campus · 真实界面截图与浏览器验收

2026-12-24 在 GitHub Actions 中以全新 Docker Compose 演示库、Redis、实际 Spring Boot JAR、实际 Vue/Vite 前端运行。全部页面由 Chrome/Playwright 截取；不是设计稿或生成式图片。全部账号、课程和记录均为合成演示数据。

**[本次成功 CI](https://github.com/Kal-tist-star/smart-campus/actions/runs/51575708263)** · **[截图原始产物](https://github.com/Kal-tist-star/smart-campus/actions/runs/51575708263/artifacts/17762934347)** （GitHub Actions 产物可能到期，本目录中的截图不依赖产物保存期限。）

| 实际检查 | 结果 |
|---|---|
| 登录页 | 页面真实渲染，可见四类演示角色按钮 |
| 虚构学生登录及首页 | 认证成功，课表与四项业务指标加载完成 |
| 成绩与 GPA | 个人成绩 / GPA 可见、校验课程中文文本正常 |
| 资源归属检查 | 本人 GPA 请求 HTTP 200；另一个已知虚构学生 GPA 请求 HTTP 403 |
| AI 助手入口 | 问答/办事入口与申请按钮渲染；未提交模型请求 |
| 虚构管理员登录及看板 | 登录成功，实际聚合指标及图表正常渲染 |

## 真实截图

| 文件 | 说明 |
|---|---|
| [01-login.webp](01-login.webp) | 登录工作台与四类演示身份 |
| [02-student-workbench.webp](02-student-workbench.webp) | 学习首页、课表与快捷入口 |
| [03-grades.webp](03-grades.webp) | 虚构学生成绩与 GPA |
| [04-ai-assistant.webp](04-ai-assistant.webp) | 智能助手初始页，未调用模型 |
| [05-admin-dashboard.webp](05-admin-dashboard.webp) | 虚构运营统计，AI 调用为 0 |

## 复现

参考 [自动验收工作流](../../.github/workflows/portfolio-showcase.yml)；取证脚本位于 [capture.py](capture.py)。

1. 在一个全新隔离环境，依首页说明生成随机数据库密码与 JWT 密钥。
2. 使用 `docker compose -f compose.yaml -f docs/showcase/compose.capture.yaml up -d`。附加配置只针对截图及独立合成演示库，为 MySQL 客户端指定 `utf8mb4`，避免 SQL 文件分别执行时部分初始化中文出现乱码；不改变业务代码及表结构。
3. 使用工作流中的 JDK 17、Node.js 24、Python 3.12 和 Chrome，构建并启动实际应用。Playwright 与 Pillow 只用于截图。
4. 从隔离库查询另一个虚构学生 ID，保存为 `FOREIGN_DEMO_ID` 环境变量；运行 `python docs/showcase/capture.py`。脚本采用真实登录按钮、实际页面导航和 HTTP 响应校验，截图将写入本地 `showcase-artifacts/`。不要使用真实学生记录。
5. 仅对专门为此验证准备的新容器和临时数据卷清理；不要将 `docker compose down -v` 用到持久化业务库。

## 验证边界

此次 CI 重建前后端、启动真实服务、完成 6 项 UI/HTTP 检查，但没有重跑历史 333 项 Maven 测试，没有发起真实 LLM 调用、审批写入、全量浏览器流程、生产性能/安全审计。原有已通过的历史测试结果见 [公开版验证记录](../verification.md)。
