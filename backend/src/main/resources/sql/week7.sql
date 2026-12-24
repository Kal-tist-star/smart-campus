-- =====================================================
-- v2: 会话持久化 + 教务审批流（退课/请假/补选）
-- 说明：本脚本按演示库编写，可重复执行（approval_rule 会先清空再插入）
-- =====================================================
USE smart_campus;

-- 1) 班级导师（辅导员）：复用 teacher，不新增角色
SET @col := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = 'smart_campus' AND table_name = 'clazz' AND column_name = 'counselor_id');
SET @ddl := IF(@col = 0,
  'ALTER TABLE clazz ADD COLUMN counselor_id BIGINT NULL COMMENT ''班级导师(辅导员)教师ID''',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) AI 会话
CREATE TABLE IF NOT EXISTS ai_conversation (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  username VARCHAR(50) NOT NULL,
  title VARCHAR(100),
  last_message_at DATETIME,
  deleted TINYINT NOT NULL DEFAULT 0,
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_username_time (username, last_message_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI会话';

CREATE TABLE IF NOT EXISTS ai_message (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  conversation_id BIGINT NOT NULL,
  role VARCHAR(20) NOT NULL,
  content TEXT,
  sources_json TEXT,
  card_json TEXT,
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
  KEY idx_conversation (conversation_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI会话消息';

-- 3) 审批
CREATE TABLE IF NOT EXISTS approval_rule (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  type VARCHAR(32) NOT NULL,
  condition_code VARCHAR(32) NOT NULL,
  priority INT NOT NULL DEFAULT 0,
  step_no INT NOT NULL,
  approver_type VARCHAR(32) NOT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  KEY idx_type_rule (type, condition_code, step_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批规则链';

CREATE TABLE IF NOT EXISTS approval_request (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  request_no VARCHAR(32) NOT NULL UNIQUE,
  type VARCHAR(32) NOT NULL,
  student_id BIGINT NOT NULL,
  title VARCHAR(128),
  reason TEXT NOT NULL,
  payload_json TEXT,
  status VARCHAR(20) NOT NULL,
  current_step INT NOT NULL DEFAULT 1,
  current_approver_id BIGINT,
  submitted_at DATETIME,
  decided_at DATETIME,
  decision_comment VARCHAR(500),
  expires_at DATETIME,
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_student (student_id, status),
  KEY idx_approver (current_approver_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批申请';

CREATE TABLE IF NOT EXISTS approval_step (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  request_id BIGINT NOT NULL,
  step_no INT NOT NULL,
  approver_type VARCHAR(32) NOT NULL,
  approver_id BIGINT NOT NULL,
  status VARCHAR(20) NOT NULL,
  comment VARCHAR(500),
  decided_at DATETIME,
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_request (request_id, step_no),
  KEY idx_approver (approver_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批步骤';

CREATE TABLE IF NOT EXISTS leave_record (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  request_id BIGINT NOT NULL UNIQUE,
  student_id BIGINT NOT NULL,
  start_date DATE NOT NULL,
  end_date DATE NOT NULL,
  days INT NOT NULL,
  reason VARCHAR(500),
  status VARCHAR(20) NOT NULL DEFAULT 'APPROVED',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='请假记录';

CREATE TABLE IF NOT EXISTS notification (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  type VARCHAR(32) NOT NULL,
  title VARCHAR(128) NOT NULL,
  content VARCHAR(500),
  related_type VARCHAR(32),
  related_id BIGINT,
  is_read TINYINT NOT NULL DEFAULT 0,
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
  KEY idx_user_read (user_id, is_read, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站内通知';

-- 4) 演示种子：学院/专业/班级/教师/学生
UPDATE department SET name = '演示计算机学院'
WHERE name LIKE '演示计算机学院%';

INSERT INTO department (name)
SELECT '演示计算机学院' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM department WHERE name = '演示计算机学院');
SET @dept = (SELECT id FROM department WHERE name = '演示计算机学院' LIMIT 1);

INSERT INTO major (name, department_id)
SELECT '软件工程', @dept FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM major WHERE name = '软件工程' AND department_id = @dept);
SET @major = (SELECT id FROM major WHERE name = '软件工程' AND department_id = @dept LIMIT 1);

-- 教师账号 t1001 演示教师甲（任课教师）/ t2001 演示辅导员乙（辅导员）
-- 演示密码 CampusDemo!2026，复用 admin 的 BCrypt 哈希
INSERT INTO sys_user (username, password, real_name, role)
SELECT 't1001', '$2b$10$jhBAyQKy1ZsRlkdZR1Sk5eEssruwiT.SjPWyYcKDMQ7pND4DiKvem', '演示教师甲', 'TEACHER'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 't1001');
INSERT INTO sys_user (username, password, real_name, role)
SELECT 't2001', '$2b$10$jhBAyQKy1ZsRlkdZR1Sk5eEssruwiT.SjPWyYcKDMQ7pND4DiKvem', '演示辅导员乙', 'TEACHER'
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = 't2001');

INSERT INTO teacher (teacher_no, name, title, department_id)
SELECT 't1001', '演示教师甲', '讲师', @dept FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM teacher WHERE teacher_no = 't1001');
INSERT INTO teacher (teacher_no, name, title, department_id)
SELECT 't2001', '演示辅导员乙', '辅导员', @dept FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM teacher WHERE teacher_no = 't2001');
SET @t1 = (SELECT id FROM teacher WHERE teacher_no = 't1001' LIMIT 1);
SET @t2 = (SELECT id FROM teacher WHERE teacher_no = 't2001' LIMIT 1);

INSERT INTO clazz (name, major_id, grade, counselor_id)
SELECT '演示软件工程班', @major, '2023', @t2 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM clazz WHERE name = '演示软件工程班');
SET @clazz = (SELECT id FROM clazz WHERE name = '演示软件工程班' LIMIT 1);

UPDATE student SET class_id = @clazz WHERE student_no = '9000001';
UPDATE course SET teacher_id = @t1 WHERE id IN (1, 2, 3, 4);

-- 补选演示：人工智能导论设为满员
UPDATE course SET capacity = 50, selected_count = 50 WHERE name = '人工智能导论';

-- 选课推荐演示：同一天有一门有余量的课程
INSERT INTO course (name, credit, hours, teacher_id, nature, schedule_time, capacity, semester, selected_count)
SELECT '数据可视化', 2, 32, @t1, '选修', '周三5-6节', 50, '2026-2027-1', 0
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM course WHERE name = '数据可视化');

-- 5) 审批规则链
DELETE FROM approval_rule;
INSERT INTO approval_rule (type, condition_code, priority, step_no, approver_type) VALUES
('COURSE_DROP', 'DROP_WINDOW_CLOSED', 20, 1, 'COURSE_TEACHER'),
('COURSE_DROP', 'DROP_WINDOW_CLOSED', 20, 2, 'ADMIN'),
('COURSE_DROP', 'ALWAYS', 10, 1, 'COURSE_TEACHER'),
('COURSE_ADD', 'COURSE_FULL', 20, 1, 'COURSE_TEACHER'),
('COURSE_ADD', 'COURSE_FULL', 20, 2, 'ADMIN'),
('COURSE_ADD', 'ALWAYS', 10, 1, 'COURSE_TEACHER'),
('LEAVE', 'LEAVE_DAYS_GT_3', 20, 1, 'CLASS_COUNSELOR'),
('LEAVE', 'LEAVE_DAYS_GT_3', 20, 2, 'ADMIN'),
('LEAVE', 'ALWAYS', 10, 1, 'CLASS_COUNSELOR');

-- 清理第3周学分上限测试课程（40 学分），避免学生端看到不现实的课程
DELETE FROM course WHERE name = '高学分课程';

SELECT 'v2 schema ready' AS result;
