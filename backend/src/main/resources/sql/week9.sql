-- =====================================================
-- v2.2: 演示学生名单，让课程人数/教师成绩名单与 50/50 满员演示一致
-- 可重复执行；只补数据，不改已有学生
-- =====================================================
USE smart_campus;

-- 1) 50 名演示学生（无独立登录账号，仅用于课程名单/成绩录入演示）
INSERT INTO student (student_no, name, gender, class_id)
SELECT CONCAT('9000', LPAD(n, 3, '0')),
       CONCAT('演示学生', LPAD(n - 100, 2, '0')),
       IF(n % 2 = 0, '女', '男'),
       1
FROM (SELECT 101 AS n UNION ALL SELECT 102 AS n UNION ALL SELECT 103 AS n UNION ALL SELECT 104 AS n UNION ALL SELECT 105 AS n UNION ALL SELECT 106 AS n UNION ALL SELECT 107 AS n UNION ALL SELECT 108 AS n UNION ALL SELECT 109 AS n UNION ALL SELECT 110 AS n UNION ALL SELECT 111 AS n UNION ALL SELECT 112 AS n UNION ALL SELECT 113 AS n UNION ALL SELECT 114 AS n UNION ALL SELECT 115 AS n UNION ALL SELECT 116 AS n UNION ALL SELECT 117 AS n UNION ALL SELECT 118 AS n UNION ALL SELECT 119 AS n UNION ALL SELECT 120 AS n UNION ALL SELECT 121 AS n UNION ALL SELECT 122 AS n UNION ALL SELECT 123 AS n UNION ALL SELECT 124 AS n UNION ALL SELECT 125 AS n UNION ALL SELECT 126 AS n UNION ALL SELECT 127 AS n UNION ALL SELECT 128 AS n UNION ALL SELECT 129 AS n UNION ALL SELECT 130 AS n UNION ALL SELECT 131 AS n UNION ALL SELECT 132 AS n UNION ALL SELECT 133 AS n UNION ALL SELECT 134 AS n UNION ALL SELECT 135 AS n UNION ALL SELECT 136 AS n UNION ALL SELECT 137 AS n UNION ALL SELECT 138 AS n UNION ALL SELECT 139 AS n UNION ALL SELECT 140 AS n UNION ALL SELECT 141 AS n UNION ALL SELECT 142 AS n UNION ALL SELECT 143 AS n UNION ALL SELECT 144 AS n UNION ALL SELECT 145 AS n UNION ALL SELECT 146 AS n UNION ALL SELECT 147 AS n UNION ALL SELECT 148 AS n UNION ALL SELECT 149 AS n UNION ALL SELECT 150 AS n) nums
WHERE NOT EXISTS (
  SELECT 1 FROM student s WHERE s.student_no = CONCAT('9000', LPAD(n, 3, '0'))
);

-- 2) 课程名单：高数 20 人 / 英语 15 人 / 数据结构 10 人 / 人工智能导论 50 人 / 离散数学 5 人
INSERT INTO selection (student_id, course_id, score, score_type, status)
SELECT s.id, c.id, NULL, 'normal', 1
FROM student s JOIN course c ON c.name = '高等数学'
WHERE s.student_no BETWEEN '9000101' AND '9000120'
  AND NOT EXISTS (SELECT 1 FROM selection x WHERE x.student_id = s.id AND x.course_id = c.id);

INSERT INTO selection (student_id, course_id, score, score_type, status)
SELECT s.id, c.id, NULL, 'normal', 1
FROM student s JOIN course c ON c.name = '大学英语'
WHERE s.student_no BETWEEN '9000121' AND '9000135'
  AND NOT EXISTS (SELECT 1 FROM selection x WHERE x.student_id = s.id AND x.course_id = c.id);

INSERT INTO selection (student_id, course_id, score, score_type, status)
SELECT s.id, c.id, NULL, 'normal', 1
FROM student s JOIN course c ON c.name = '数据结构'
WHERE s.student_no BETWEEN '9000136' AND '9000145'
  AND NOT EXISTS (SELECT 1 FROM selection x WHERE x.student_id = s.id AND x.course_id = c.id);

INSERT INTO selection (student_id, course_id, score, score_type, status)
SELECT s.id, c.id, NULL, 'normal', 1
FROM student s JOIN course c ON c.name = '人工智能导论'
WHERE s.student_no BETWEEN '9000101' AND '9000150'
  AND NOT EXISTS (SELECT 1 FROM selection x WHERE x.student_id = s.id AND x.course_id = c.id);

INSERT INTO selection (student_id, course_id, score, score_type, status)
SELECT s.id, c.id, NULL, 'normal', 1
FROM student s JOIN course c ON c.name = '离散数学'
WHERE s.student_no BETWEEN '9000146' AND '9000150'
  AND NOT EXISTS (SELECT 1 FROM selection x WHERE x.student_id = s.id AND x.course_id = c.id);

-- 3) 人数以真实选课记录为准；人工智能导论保留满员
UPDATE course c
SET selected_count = (SELECT COUNT(*) FROM selection s WHERE s.course_id = c.id AND s.status = 1);
UPDATE course SET capacity = 50, selected_count = 50 WHERE name = '人工智能导论';

SELECT 'week9 roster ready' AS result;
