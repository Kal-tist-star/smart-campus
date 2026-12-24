-- Fresh portfolio demo-only synthetic fixture. Never run against real campus data.
SET NAMES utf8mb4;
USE smart_campus;
INSERT INTO sys_user (username,password,real_name,role) VALUES
('9000001','$2b$10$jhBAyQKy1ZsRlkdZR1Sk5eEssruwiT.SjPWyYcKDMQ7pND4DiKvem','演示学生甲','STUDENT');
INSERT INTO student (student_no,name,gender) VALUES ('9000001','演示学生甲','男');
INSERT INTO course (name,credit,hours,nature,schedule_time,capacity,semester,selected_count) VALUES
('高等数学',4,64,'必修','周一1-2节',30,'2026-2027-1',1),
('大学英语',3,48,'必修','周二3-4节',30,'2026-2027-1',1),
('数据结构',3,48,'必修','周三5-6节',30,'2026-2027-1',1),
('人工智能导论',2,32,'选修','周四7-8节',50,'2026-2027-1',0);
INSERT INTO selection (student_id,course_id,score,score_type,status)
SELECT s.id,c.id,CASE c.name WHEN '高等数学' THEN 86 WHEN '大学英语' THEN 89 ELSE NULL END,'normal',1
FROM student s,course c WHERE s.student_no='9000001' AND c.name IN ('高等数学','大学英语','数据结构');
