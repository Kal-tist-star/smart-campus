-- 在目标库中执行，不切换数据库。业务数据与演示种子分离。
CREATE TABLE IF NOT EXISTS academic_policy (
 semester VARCHAR(20) NOT NULL, version VARCHAR(32) NOT NULL, valid_from DATE NOT NULL, valid_to DATE NOT NULL,
 audience VARCHAR(64) NOT NULL, source_url VARCHAR(255) NOT NULL, paragraph VARCHAR(120) NOT NULL,
 excerpt VARCHAR(800) NOT NULL, reviewer VARCHAR(50) NOT NULL, published BOOLEAN NOT NULL DEFAULT FALSE,
 PRIMARY KEY(semester,version)
);
CREATE TABLE IF NOT EXISTS teaching_day (
 semester VARCHAR(20) NOT NULL, actual_date DATE NOT NULL, version INT NOT NULL, PRIMARY KEY(semester,actual_date)
);
CREATE TABLE IF NOT EXISTS teaching_session (
 course_id BIGINT NOT NULL, actual_date DATE NOT NULL, section VARCHAR(20) NOT NULL, room VARCHAR(80),
 active BOOLEAN NOT NULL DEFAULT TRUE, PRIMARY KEY(course_id,actual_date,section)
);
CREATE TABLE IF NOT EXISTS exam_office (
 course_id BIGINT PRIMARY KEY, department_id BIGINT NOT NULL, reviewer_id BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS exam_session (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, semester VARCHAR(20) NOT NULL, batch VARCHAR(40) NOT NULL,
 kind VARCHAR(16) NOT NULL, course_id BIGINT NOT NULL, campus VARCHAR(60), room VARCHAR(60),
 starts_at DATETIME, ends_at DATETIME, deadline DATETIME, channel VARCHAR(120), version INT NOT NULL DEFAULT 1,
 published BOOLEAN NOT NULL DEFAULT FALSE, UNIQUE KEY uk_batch_course(semester,batch,course_id)
);
CREATE TABLE IF NOT EXISTS exam_candidate (
 exam_id BIGINT NOT NULL, student_id BIGINT NOT NULL, defer_request_id BIGINT UNIQUE,
 PRIMARY KEY(exam_id,student_id), KEY idx_candidate(student_id)
);
CREATE TABLE IF NOT EXISTS approval_preview (
 id CHAR(36) PRIMARY KEY, student_id BIGINT NOT NULL, action VARCHAR(32) NOT NULL,
 fingerprint CHAR(64) NOT NULL, expires_at DATETIME NOT NULL,
 retry_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin, body_hash CHAR(64), request_id BIGINT UNIQUE,
 UNIQUE KEY uk_retry(student_id,retry_key), KEY idx_expiry(expires_at)
);
CREATE TABLE IF NOT EXISTS approval_outbox (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, kind VARCHAR(32) NOT NULL,
 title VARCHAR(128) NOT NULL, content VARCHAR(500) NOT NULL, request_id BIGINT NOT NULL,
 UNIQUE KEY uk_delivery(request_id,user_id,kind)
);
-- 补齐早期脚本漏掉的两列
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='ai_chat_log' AND column_name='rating'),'SELECT 1','ALTER TABLE ai_chat_log ADD rating TINYINT NULL');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='operation_log' AND column_name='cost_ms'),'SELECT 1','ALTER TABLE operation_log ADD cost_ms INT NULL');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;
