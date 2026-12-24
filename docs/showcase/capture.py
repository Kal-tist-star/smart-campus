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
    results.append("Actual AI assistant entry rendered, no model request submitted")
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
    instance.close()

(OUT / "browser-checks.txt").write_text("\n".join("PASS: " + r for r in results) + "\n", encoding="utf-8")
print("\n".join("PASS: " + r for r in results))
