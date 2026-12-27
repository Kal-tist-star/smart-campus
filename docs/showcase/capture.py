"""Capture actual UI against a fresh, isolated synthetic demonstration stack."""
import os
import re
from io import BytesIO
from pathlib import Path
from PIL import Image
from playwright.sync_api import sync_playwright, expect

BASE = "http://127.0.0.1:5173"
OUT = Path("showcase-artifacts")
OUT.mkdir(exist_ok=True)
results = []

def capture(page, filename):
    data = page.screenshot(animations="disabled", full_page=False)
    with Image.open(BytesIO(data)) as image:
        image.convert("RGB").save(OUT / filename, "WEBP", quality=83, method=6)

def login(page, role):
    page.goto(BASE + "/#/login")
    page.evaluate("localStorage.clear()")
    page.reload()
    page.get_by_role("button", name=role, exact=True).click()
    page.get_by_role("button", name=f"以{role}身份登录", exact=True).click()
    page.wait_for_url("**/#/home", timeout=30000)

with sync_playwright() as browser:
    instance = browser.chromium.launch(channel="chrome", headless=True, args=["--no-sandbox"])
    context = instance.new_context(viewport={"width": 1440, "height": 1000}, device_scale_factor=1, locale="zh-CN", reduced_motion="reduce")
    page = context.new_page()
    page.set_default_timeout(20000)
    page.goto(BASE + "/#/login")
    expect(page.get_by_role("heading", name="登录教务工作台", exact=True)).to_be_visible()
    capture(page, "01-login.webp")
    results.append("Actual login page rendered")
    login(page, "学生")
    expect(page.get_by_role("heading", name="学习工作台", exact=True)).to_be_visible()
    expect(page.locator(".home-stat")).to_have_count(4)
    expect(page.get_by_text("本周课表", exact=False).first).to_be_visible()
    page.evaluate("document.fonts.ready")
    capture(page, "02-student-workbench.webp")
    results.append("Synthetic student authenticated; dashboard and timetable rendered")
    page.goto(BASE + "/#/scores")
    expect(page.get_by_role("heading", name="成绩与绩点", exact=True)).to_be_visible()
    expect(page.locator(".gpa-num")).to_have_text(re.compile(r"^\d+(\.\d+)?$"))
    expect(page.get_by_text("高等数学", exact=True).first).to_be_visible()
    expect(page.locator(".score-table")).not_to_contain_text(re.compile(r"[æçåèéï¤�]"))
    capture(page, "03-grades.webp")
    results.append("Synthetic student GPA and named course grade rendered")
    token = page.evaluate("localStorage.getItem('sc_token')")
    assert token, "Session token missing"
    auth = {"Authorization": "Bearer " + token}
    me = context.request.get(BASE + "/api/student/me", headers=auth)
    assert me.status == 200 and me.json().get("code") == 200
    student_id = me.json()["data"]["id"]
    own = context.request.get(BASE + f"/api/selection/gpa?studentId={student_id}", headers=auth)
    assert own.status == 200 and own.json().get("code") == 200, "Own GPA rejected"
    foreign_id = int(os.environ["FOREIGN_DEMO_ID"])
    assert foreign_id != student_id
    forbidden = context.request.get(BASE + f"/api/selection/gpa?studentId={foreign_id}", headers=auth)
    assert forbidden.status == 403, f"Expected HTTP 403, got {forbidden.status}"
    results.append("Authenticated own GPA HTTP 200; different known synthetic student GPA HTTP 403")
    page.goto(BASE + "/#/ai")
    expect(page.get_by_text("教务智能助手", exact=True).first).to_be_visible()
    expect(page.locator("textarea[aria-label='咨询教务问题或描述办事需求']")).to_be_visible()
    expect(page.get_by_role("button", name="我的申请", exact=True)).to_be_visible()
    capture(page, "04-ai-assistant.webp")
    results.append("Actual AI assistant entry rendered")
    current = context.request.get(BASE + "/api/config/semester")
    assert current.status == 200 and current.json()["data"]["semester"] == "2026-2027-1"
    results.append("Browser bootstrap reads the non-personal server semester")
    page.locator("textarea[aria-label='咨询教务问题或描述办事需求']").fill("我现在想知道本学期绩点是多少，有什么提升建议？")
    page.get_by_role("button", name="发送", exact=True).click()
    expect(page.locator(".msg-list")).to_contain_text("复习计划", timeout=30000)
    expect(page.locator(".msg-list")).to_contain_text("3.7")
    capture(page, "06-offline-gpa.webp")
    results.append("Real student GPA query resolves from records despite no Ollama")
    safe = context.request.post(BASE + "/api/ai/chat/unified", headers=auth,
        data={"message": "退课需要什么条件？"})
    assert safe.status == 200
    assert "不能替学校确认规定" in safe.json()["data"]["answer"]
    results.append("Policy without evidence refuses rather than fabricating")
    page.goto(BASE + "/#/academic")
    expect(page.get_by_text("软件工程 · 17 学分虚构教学示例", exact=False).first).to_be_visible(timeout=30000)
    expect(page.get_by_text("人工智能导论", exact=True).first).to_be_visible()
    capture(page, "07-demo-academic.webp")
    results.append("Synthetic training plan renders labeled credit gaps")
    page.goto(BASE + "/#/courses")
    expect(page.get_by_role("heading", name="课程与选课", exact=True)).to_be_visible()
    page.get_by_placeholder("搜索课程名").fill("数据结构")
    page.get_by_role("button", name="搜索", exact=True).click()
    page.get_by_role("button", name="预览退课", exact=True).first.click()
    page.get_by_placeholder("请说明原因（必填，将展示给审批老师）").fill("隔离测试：个人课业计划调整。")
    expect(page.get_by_role("button", name="提交申请", exact=True)).to_be_enabled(timeout=20000)
    page.get_by_role("button", name="提交申请", exact=True).click()
    expect(page.get_by_role("button", name="确认提交", exact=True)).to_be_visible()
    box = page.locator(".el-message-box").bounding_box()
    assert box and box["width"] <= 500, f"Confirmation dialog too wide: {box}"
    capture(page, "08-compact-confirm.webp")
    page.get_by_role("button", name="确认提交", exact=True).click()
    expect(page.get_by_text("审批中", exact=True).first).to_be_visible(timeout=20000)
    login(page, "教师")
    page.goto(BASE + "/#/approvals")
    page.locator(".queue-row").filter(has_text="数据结构").first.click()
    page.get_by_role("button", name="通过", exact=True).click()
    page.get_by_placeholder("可填写审批意见").fill("隔离演示通过")
    page.get_by_role("button", name="确认", exact=True).click()
    expect(page.get_by_text("没有等待你处理的申请", exact=True)).to_be_visible(timeout=20000)
    login(page, "学生")
    expect(page.get_by_text("10 / 30", exact=False).first).to_be_visible(timeout=20000)
    student_token = page.evaluate("localStorage.getItem('sc_token')")
    mine = context.request.get(BASE + "/api/approvals/mine", headers={"Authorization": "Bearer " + student_token})
    assert any(x["status"] == "APPROVED" and x["payload"]["courseName"] == "数据结构" for x in mine.json()["data"])
    results.append("Browser student course drop, teacher approval and updated credits confirmed")
    page.set_viewport_size({"width":390, "height":844})
    expect(page.locator(".mobile-nav").get_by_role("link", name="智能助手")).to_be_visible()
    capture(page, "09-mobile-assistant-entry.webp")
    results.append("390px mobile assistant shortcut remains directly visible")
    page.set_viewport_size({"width":1440,"height":1000})
    login(page, "管理员")
    expect(page.get_by_role("heading", name="教务工作台", exact=True)).to_be_visible()
    page.set_viewport_size({"width": 1440, "height": 1200})
    page.goto(BASE + "/#/admin/dashboard")
    expect(page.get_by_role("heading", name="数据看板", exact=True)).to_be_visible()
    expect(page.locator(".stat-card")).to_have_count(4)
    expect(page.locator(".chart canvas").first).to_be_visible()
    page.wait_for_timeout(1500)  # Wait for the ECharts initial render animation.
    capture(page, "05-admin-dashboard.webp")
    results.append("Synthetic admin authenticated; real aggregate chart and metrics rendered")
    page.goto(BASE + "/#/admin/logs")
    expect(page.get_by_text("审批通过", exact=True).first).to_be_visible(timeout=20000)
    capture(page, "10-admin-approved-audit.webp")
    results.append("Admin audit records actual teacher approval")
    instance.close()

(OUT / "browser-checks.txt").write_text("\n".join("PASS: " + r for r in results) + "\n", encoding="utf-8")
print("\n".join("PASS: " + r for r in results))
