-- =====================================================
-- 第7周:系统测试支持
-- 1) 选课唯一约束(并发重复选课的数据库级兜底)
-- 2) 并发测试用课程种子(容量 1 / 容量 2)
-- =====================================================
USE smart_campus;

-- 1) 唯一索引:同一学生同一课程唯一(防并发重复选课)
-- 注:该索引已在 week3.sql 建表时创建(uk_student_course),此处无需重复添加
-- ALTER TABLE selection ADD UNIQUE KEY uk_student_course (student_id, course_id);

-- 2) 并发测试课程(容量 1 与容量 2,用于抢课测试)
INSERT INTO course (name, credit, hours, nature, schedule_time, capacity, semester, selected_count)
VALUES ('并发测试课程A(容量1)', 1, 16, '选修', '周五5-6节', 1, '2026-2027-1', 0),
       ('并发测试课程B(容量2)', 1, 16, '选修', '周五7-8节', 2, '2026-2027-1', 0);

SELECT id, name, capacity, selected_count FROM course WHERE name LIKE '并发测试%';
