-- Only for the isolated synthetic compose fixture; never execute against a real campus.
SET NAMES utf8mb4;
USE smart_campus;
START TRANSACTION;
SET @demo_student := (SELECT s.id FROM student s JOIN sys_user u ON u.username=s.student_no
 WHERE s.student_no='9000001' AND s.name='演示学生甲' AND u.real_name='演示学生甲' AND u.role='STUDENT' LIMIT 1);
INSERT INTO department(name)
SELECT '演示院系' WHERE @demo_student IS NOT NULL AND NOT EXISTS(SELECT 1 FROM department WHERE name='演示院系');
SET @demo_dept := (SELECT id FROM department WHERE name='演示院系' ORDER BY id LIMIT 1);
INSERT INTO major(name,department_id)
SELECT '软件工程（演示）',@demo_dept WHERE @demo_student IS NOT NULL AND @demo_dept IS NOT NULL
 AND NOT EXISTS(SELECT 1 FROM major WHERE department_id=@demo_dept AND name='软件工程（演示）');
SET @demo_major := (SELECT id FROM major WHERE department_id=@demo_dept AND name='软件工程（演示）' ORDER BY id LIMIT 1);
UPDATE student SET education_level='本科',enroll_year='2023',graduate_year='2027',major_id=@demo_major
WHERE id=@demo_student AND @demo_major IS NOT NULL;
-- Assign stable codes only to the named synthetic course fixtures.
UPDATE course SET course_code=CASE name WHEN '高等数学' THEN 'DEMO-MATH' WHEN '大学英语' THEN 'DEMO-ENG'
 WHEN '数据结构' THEN 'DEMO-DS' WHEN '离散数学' THEN 'DEMO-DISCRETE'
 WHEN '人工智能导论' THEN 'DEMO-AI' WHEN '数据可视化' THEN 'DEMO-VIS' END,
 course_category=CASE WHEN name IN ('大学英语','高等数学') THEN 'REQUIRED_GENERAL'
 WHEN name IN ('人工智能导论','数据可视化') THEN 'ELECTIVE_MAJOR' ELSE 'REQUIRED_MAJOR' END
WHERE @demo_student IS NOT NULL AND course_code IS NULL AND semester='2026-2027-1'
 AND name IN ('高等数学','大学英语','数据结构','离散数学','人工智能导论','数据可视化');
INSERT INTO training_plan(code,version,title,major_id,education_level,enroll_year,total_credits,status,valid_from,valid_to,is_sample,source_note,reviewer,published_at)
SELECT 'DEMO-SWE',1,'软件工程 · 17 学分虚构教学示例',@demo_major,'本科','2023',17,'PUBLISHED','2023-09-01','2030-12-31',TRUE,
 '仅为功能演示的虚构短方案，不代表任何院校真实毕业要求或毕业资格。','演示管理员',NOW()
WHERE @demo_student IS NOT NULL AND @demo_major IS NOT NULL AND NOT EXISTS(SELECT 1 FROM training_plan WHERE code='DEMO-SWE' AND version=1);
SET @demo_plan := (SELECT id FROM training_plan WHERE code='DEMO-SWE' AND version=1 AND is_sample=TRUE LIMIT 1);
INSERT IGNORE INTO plan_group(plan_id,group_code,group_name,category,required_credits)
SELECT @demo_plan,'foundation','基础必修','REQUIRED_GENERAL',7 WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL
UNION ALL SELECT @demo_plan,'major','专业必修','REQUIRED_MAJOR',6 WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL
UNION ALL SELECT @demo_plan,'elective','专业选修','ELECTIVE_MAJOR',4 WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL;
INSERT IGNORE INTO plan_course(plan_id,course_code,course_name,group_code,credits,recommended_term,is_required)
SELECT @demo_plan,'DEMO-MATH','高等数学','foundation',4,'2023-2024-1',TRUE WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL
UNION ALL SELECT @demo_plan,'DEMO-ENG','大学英语','foundation',3,'2023-2024-1',TRUE WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL
UNION ALL SELECT @demo_plan,'DEMO-DS','数据结构','major',3,'2026-2027-1',TRUE WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL
UNION ALL SELECT @demo_plan,'DEMO-DISCRETE','离散数学','major',3,'2026-2027-1',TRUE WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL
UNION ALL SELECT @demo_plan,'DEMO-AI','人工智能导论','elective',2,'2026-2027-2',FALSE WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL
UNION ALL SELECT @demo_plan,'DEMO-VIS','数据可视化','elective',2,'2026-2027-2',FALSE WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL;
INSERT IGNORE INTO course_prereq(plan_id,course_code,prereq_code)
SELECT @demo_plan,'DEMO-DS','DEMO-MATH' WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL
UNION ALL SELECT @demo_plan,'DEMO-AI','DEMO-DS' WHERE @demo_student IS NOT NULL AND @demo_plan IS NOT NULL;
COMMIT;
