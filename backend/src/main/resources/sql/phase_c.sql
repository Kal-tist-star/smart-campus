-- 选定目标库，先执行 phase_ab.sql。仅建结构，不修改原排课、考勤与公告。
-- 原有个人档案接口读取两列，旧建表脚本没有声明。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='teacher' AND column_name='phone'),'SELECT 1','ALTER TABLE teacher ADD phone VARCHAR(20) NULL');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='sys_user' AND column_name='email'),'SELECT 1','ALTER TABLE sys_user ADD email VARCHAR(100) NULL');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;
CREATE TABLE IF NOT EXISTS campus_event (
 event_id CHAR(36) NOT NULL, revision INT NOT NULL, notice_id BIGINT NOT NULL,
 source_hash CHAR(64) NOT NULL, original TEXT NOT NULL, paragraph INT NOT NULL,
 semester VARCHAR(20) NOT NULL, title VARCHAR(100) NOT NULL, grade VARCHAR(10) NOT NULL,
 major_id BIGINT, deadline DATETIME NOT NULL, place VARCHAR(100), materials VARCHAR(300),
 entry_path VARCHAR(64) NOT NULL, reviewer VARCHAR(50) NOT NULL, withdrawn BOOLEAN NOT NULL DEFAULT FALSE,
 reviewed_at DATETIME DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY(event_id,revision), KEY(notice_id)
);
CREATE TABLE IF NOT EXISTS event_recipient (
 user_id BIGINT NOT NULL, event_id CHAR(36) NOT NULL, revision INT NOT NULL,
 subscribed BOOLEAN DEFAULT TRUE, handled BOOLEAN DEFAULT FALSE,
 PRIMARY KEY(user_id,event_id,revision)
);
CREATE TABLE IF NOT EXISTS event_reminder (
 user_id BIGINT NOT NULL, event_id CHAR(36) NOT NULL, revision INT NOT NULL,
 kind VARCHAR(12) NOT NULL, due_at DATETIME NOT NULL, state VARCHAR(12) NOT NULL DEFAULT 'PENDING',
 sent_at DATETIME, PRIMARY KEY(user_id,event_id,revision,kind), KEY(state,due_at)
);
-- 原文改动（包括受众）立即使已审核的版本失效。只在学生可见公告内按当前学籍匹配。
CREATE OR REPLACE VIEW eligible_event AS
 SELECT e.*,u.id user_id,u.username,m.name major_name,n.title notice_title
 FROM campus_event e JOIN notice n ON n.id=e.notice_id AND n.target_type IN ('ALL','STUDENT','')
 AND e.source_hash=SHA2(JSON_ARRAY(n.title,n.content,n.target_type),256)
 JOIN sys_user u ON u.role='STUDENT' AND u.status=1
 JOIN student s ON s.student_no=u.username JOIN clazz c ON c.id=s.class_id
 LEFT JOIN major m ON m.id=c.major_id
 WHERE (e.grade='ALL' OR e.grade=c.grade) AND (e.major_id IS NULL OR e.major_id=m.id)
 AND e.withdrawn=0 AND NOT EXISTS (SELECT 1 FROM campus_event v WHERE v.event_id=e.event_id AND v.revision>e.revision);

CREATE TABLE IF NOT EXISTS campus_term (
 semester VARCHAR(20) NOT NULL,campus VARCHAR(60) NOT NULL,monday DATE NOT NULL,weeks INT NOT NULL,
 version INT NOT NULL DEFAULT 1, PRIMARY KEY(semester,campus),
 CHECK(WEEKDAY(monday)=0 AND weeks BETWEEN 1 AND 30)
);
-- 同一教学班可配置多个时段，网课未安排固定时段不建规则。
CREATE TABLE IF NOT EXISTS course_period (
 course_id BIGINT NOT NULL,campus VARCHAR(60) NOT NULL,weekday INT NOT NULL,
 first_week INT NOT NULL,last_week INT NOT NULL,parity ENUM('ALL','ODD','EVEN') NOT NULL,
 start_slot INT NOT NULL,end_slot INT NOT NULL,room VARCHAR(80) NOT NULL,
 PRIMARY KEY(course_id,weekday,start_slot,first_week),
 CHECK(weekday BETWEEN 1 AND 7 AND first_week BETWEEN 1 AND last_week AND last_week<=30
 AND start_slot BETWEEN 1 AND end_slot AND end_slot<=20)
);
CREATE OR REPLACE VIEW source_lesson AS
 SELECT c.semester,c.id course_id,p.campus,d.actual_date source_date,
 IF(p.start_slot=p.end_slot,CAST(p.start_slot AS CHAR),CONCAT(p.start_slot,'-',p.end_slot)) section,p.room
 FROM course_period p JOIN course c ON c.id=p.course_id
 JOIN campus_term t ON t.semester=c.semester AND t.campus=p.campus
 JOIN teaching_day d ON d.semester=t.semester AND WEEKDAY(d.actual_date)+1=p.weekday
 WHERE FLOOR(DATEDIFF(d.actual_date,t.monday)/7)+1 BETWEEN p.first_week AND LEAST(p.last_week,t.weeks)
 AND (p.parity='ALL' OR (p.parity='ODD')=(MOD(FLOOR(DATEDIFF(d.actual_date,t.monday)/7),2)=0));
CREATE TABLE IF NOT EXISTS calendar_delivery (
 change_id BIGINT NOT NULL,user_id BIGINT NOT NULL,state VARCHAR(12) NOT NULL DEFAULT 'PENDING',
 processed_at DATETIME,PRIMARY KEY(change_id,user_id),KEY(state,change_id)
);
CREATE TABLE IF NOT EXISTS calendar_change (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, token CHAR(36) NOT NULL UNIQUE, reviewer VARCHAR(50) NOT NULL,
 semester VARCHAR(20) NOT NULL,campus VARCHAR(60) NOT NULL,version INT NOT NULL,
 draft JSON NOT NULL, snapshot JSON NOT NULL, fingerprint CHAR(64) NOT NULL,
 expires_at DATETIME NOT NULL,published_at DATETIME, KEY(semester,campus,version)
);
-- 独立记录变更过的校区日版本，未调整的规则日从 1 开始。
CREATE TABLE IF NOT EXISTS campus_day (
 semester VARCHAR(20) NOT NULL,campus VARCHAR(60) NOT NULL,actual_date DATE NOT NULL,version INT NOT NULL,
 PRIMARY KEY(semester,campus,actual_date)
);
CREATE TABLE IF NOT EXISTS session_origin (
 course_id BIGINT NOT NULL, actual_date DATE NOT NULL,section VARCHAR(20) NOT NULL,
 campus VARCHAR(60) NOT NULL,source_date DATE NOT NULL, PRIMARY KEY(course_id,actual_date,section)
);
