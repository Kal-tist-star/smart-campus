-- =====================================================
-- v2.1: 按真实教务逻辑修正演示数据
-- 1) 修正课表冲突：高数/英语原来都在周一1-2节
-- 2) 新增当前学期、未出成绩的退课演示课程「离散数学」
-- 3) 公告按 ALL/STUDENT/TEACHER 区分可见范围
-- 可重复执行
-- =====================================================
USE smart_campus;

-- 1) 公告目标受众统一为 ALL/STUDENT/TEACHER
ALTER TABLE notice MODIFY COLUMN target_type VARCHAR(20) NOT NULL DEFAULT 'ALL'
  COMMENT '目标受众: ALL/STUDENT/TEACHER';

-- 2) 同一学生不能同时上两门同一时段的课：大学英语改到周一3-4节
UPDATE course SET schedule_time = '周一3-4节'
WHERE name = '大学英语' AND schedule_time = '周一1-2节';

-- 3) 退课演示课程：当前学期、尚未出成绩
INSERT INTO course (name, credit, hours, teacher_id, nature, schedule_time, capacity, semester, selected_count)
SELECT '离散数学', 3, 48, t.id, '选修', '周二1-2节', 50, '2026-2027-1', 1
FROM teacher t
WHERE t.teacher_no = 't1001'
  AND NOT EXISTS (SELECT 1 FROM course WHERE name = '离散数学');

-- 4) 演示学生甲选上离散数学（未出成绩）；已出成绩的课程不再允许退课
INSERT INTO selection (student_id, course_id, score, score_type, status)
SELECT s.id, c.id, NULL, 'normal', 1
FROM student s, course c
WHERE s.student_no = '9000001' AND c.name = '离散数学'
  AND NOT EXISTS (SELECT 1 FROM selection x WHERE x.student_id = s.id AND x.course_id = c.id);

-- 5) 已选人数以选课记录为准；人工智能导论保留满员演示
UPDATE course c
SET selected_count = (SELECT COUNT(*) FROM selection s WHERE s.course_id = c.id AND s.status = 1);
UPDATE course SET capacity = 50, selected_count = 50 WHERE name = '人工智能导论';

-- 6) 演示公告
INSERT INTO notice (title, content, target_type, target_value, publisher_id)
SELECT '2026-2027-1 学期选课与退课安排',
       '本学期选课已开放。退课请通过课程页或智能助手提交申请，由任课教师审批；已出成绩的课程不能退课。',
       'ALL', NULL, (SELECT id FROM sys_user WHERE username = 'admin' LIMIT 1)
WHERE NOT EXISTS (SELECT 1 FROM notice WHERE title = '2026-2027-1 学期选课与退课安排');

INSERT INTO notice (title, content, target_type, target_value, publisher_id)
SELECT '补退选截止提醒',
       '本学期补退选将于本周五 17:00 截止，请及时在“课程与选课”页完成操作；逾期请走审批流程。',
       'STUDENT', NULL, (SELECT id FROM sys_user WHERE username = 'admin' LIMIT 1)
WHERE NOT EXISTS (SELECT 1 FROM notice WHERE title = '补退选截止提醒');

INSERT INTO notice (title, content, target_type, target_value, publisher_id)
SELECT '成绩录入时间安排',
       '请任课教师在第 16 周前完成成绩录入；成绩录入后学生不能再退课，请务必核对名单。',
       'TEACHER', NULL, (SELECT id FROM sys_user WHERE username = 'admin' LIMIT 1)
WHERE NOT EXISTS (SELECT 1 FROM notice WHERE title = '成绩录入时间安排');

SELECT 'week8 ready' AS result;
