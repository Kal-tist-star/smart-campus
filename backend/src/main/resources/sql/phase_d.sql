-- 阶段 D：毕业进度、挂科补救、通识补选。在目标库中执行，不切换数据库。
-- 全部语句可重复执行：建表用 IF NOT EXISTS，补列先查 information_schema。
-- 不导入业务样本，不修改 A、B、C 已有表的数据。

-- 1. 学籍：培养层次、入学年级、预计毕业届、转专业后的有效专业。
--    有效学籍由教务维护，不由学号推断；major_id 为空时沿用所在班级的专业。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='student' AND column_name='education_level'),'SELECT 1','ALTER TABLE student ADD education_level VARCHAR(16) NULL COMMENT ''培养层次: 本科/专升本/专科''');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='student' AND column_name='enroll_year'),'SELECT 1','ALTER TABLE student ADD enroll_year CHAR(4) NULL COMMENT ''入学年级''');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='student' AND column_name='graduate_year'),'SELECT 1','ALTER TABLE student ADD graduate_year CHAR(4) NULL COMMENT ''预计毕业届''');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='student' AND column_name='major_id'),'SELECT 1','ALTER TABLE student ADD major_id BIGINT NULL COMMENT ''有效专业(转专业认定后),空表示沿用班级专业''');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;

-- 2. 课程：稳定课程编号与课程类别。教学班(course.id)与课程(course_code)分离。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='course' AND column_name='course_code'),'SELECT 1','ALTER TABLE course ADD course_code VARCHAR(32) NULL COMMENT ''稳定课程编号''');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='course' AND column_name='course_category'),'SELECT 1','ALTER TABLE course ADD course_category VARCHAR(24) NULL COMMENT ''课程类别: REQUIRED_MAJOR/ELECTIVE_MAJOR/REQUIRED_GENERAL/GENERAL_ELECTIVE/PUBLIC_ART/PRACTICE/THESIS/INTERNSHIP''');
PREPARE st FROM @ddl; EXECUTE st; DEALLOCATE PREPARE st;

-- 3. 培养方案：版本、适用范围、课程组、课程与先修依赖。
CREATE TABLE IF NOT EXISTS training_plan (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 code VARCHAR(32) NOT NULL COMMENT '方案编号',
 version INT NOT NULL,
 title VARCHAR(120) NOT NULL,
 major_id BIGINT NOT NULL,
 education_level VARCHAR(16) NOT NULL,
 enroll_year CHAR(4) NOT NULL COMMENT '适用入学年级',
 total_credits DOUBLE NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/PUBLISHED/RETIRED',
 valid_from DATE NOT NULL,
 valid_to DATE NOT NULL,
 is_sample BOOLEAN NOT NULL DEFAULT TRUE COMMENT '虚构样本标注',
 source_note VARCHAR(300) NOT NULL COMMENT '来源说明',
 reviewer VARCHAR(50) NOT NULL,
 published_at DATETIME NULL,
 UNIQUE KEY uk_plan_version(code,version),
 KEY idx_plan_scope(major_id,education_level,enroll_year,status)
);
CREATE TABLE IF NOT EXISTS plan_group (
 plan_id BIGINT NOT NULL,
 group_code VARCHAR(32) NOT NULL,
 group_name VARCHAR(64) NOT NULL,
 category VARCHAR(24) NOT NULL,
 required_credits DOUBLE NOT NULL,
 PRIMARY KEY(plan_id,group_code)
);
CREATE TABLE IF NOT EXISTS plan_course (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 plan_id BIGINT NOT NULL,
 course_code VARCHAR(32) NOT NULL,
 course_name VARCHAR(50) NOT NULL,
 group_code VARCHAR(32) NOT NULL,
 credits DOUBLE NOT NULL,
 recommended_term VARCHAR(20) NULL COMMENT '建议开课学期',
 is_required BOOLEAN NOT NULL DEFAULT FALSE COMMENT '指定必修课必须通过;组内选修只计学分',
 UNIQUE KEY uk_plan_course(plan_id,course_code)
);
CREATE TABLE IF NOT EXISTS course_prereq (
 plan_id BIGINT NOT NULL,
 course_code VARCHAR(32) NOT NULL,
 prereq_code VARCHAR(32) NOT NULL,
 PRIMARY KEY(plan_id,course_code,prereq_code)
);
-- 转专业等课程替代认定：待教务认定后计入方案。
CREATE TABLE IF NOT EXISTS course_equivalence (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 student_id BIGINT NOT NULL,
 plan_id BIGINT NOT NULL,
 original_course_id BIGINT NOT NULL COMMENT '原专业已修教学班',
 target_course_code VARCHAR(32) NOT NULL COMMENT '替代为方案中的课程编号',
 status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED',
 basis VARCHAR(300) NULL COMMENT '认定条款',
 reviewer VARCHAR(50) NULL,
 decided_at DATETIME NULL,
 UNIQUE KEY uk_equiv(student_id,original_course_id,target_course_code)
);

-- 4. 考核记录：普通、补考、重修、补修分别留痕。同一课程多次修读由计算层去重。
CREATE TABLE IF NOT EXISTS assessment_record (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 student_id BIGINT NOT NULL,
 course_id BIGINT NOT NULL COMMENT '教学班',
 course_code VARCHAR(32) NULL COMMENT '冗余编号,为空时取教学班当前编号',
 semester VARCHAR(20) NOT NULL,
 kind VARCHAR(16) NOT NULL COMMENT 'NORMAL/RESIT/RETAKE/MAKEUP',
 score DECIMAL(5,1) NULL,
 passed BOOLEAN NULL COMMENT '权威结果;为空时按成绩>=60',
 recorded_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 source_note VARCHAR(200) NULL,
 KEY idx_ar_student(student_id,course_code),
 KEY idx_ar_course(student_id,course_id)
);
-- 正式补考资格名单：未发布或无记录时不得由低分推断资格。
CREATE TABLE IF NOT EXISTS resit_roster (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 semester VARCHAR(20) NOT NULL,
 batch VARCHAR(40) NOT NULL,
 course_id BIGINT NOT NULL,
 student_id BIGINT NOT NULL,
 published BOOLEAN NOT NULL DEFAULT FALSE,
 published_at DATETIME NULL,
 UNIQUE KEY uk_resit(semester,batch,course_id,student_id)
);

-- 5. 重修、补修制度版本：按学期、毕业届与有效期匹配，发布后保留旧版。
CREATE TABLE IF NOT EXISTS remedy_rule (
 semester VARCHAR(20) NOT NULL,
 version VARCHAR(32) NOT NULL,
 audience VARCHAR(64) NOT NULL COMMENT '适用对象原文',
 scope VARCHAR(16) NOT NULL COMMENT 'GRADUATE_YEAR 仅指定届; OTHERS 除指定届外在校生',
 graduate_year CHAR(4) NULL COMMENT '指定毕业届',
 max_retake INT NULL COMMENT '每学期重修上限;空表示不受限',
 excluded_categories VARCHAR(200) NOT NULL COMMENT '不组织重修补修的类别,逗号分隔',
 exception_categories VARCHAR(200) NOT NULL COMMENT '例外类别,逗号分隔',
 source_url VARCHAR(255) NOT NULL,
 paragraph VARCHAR(120) NOT NULL,
 excerpt VARCHAR(800) NOT NULL,
 reviewer VARCHAR(50) NOT NULL,
 published BOOLEAN NOT NULL DEFAULT FALSE,
 valid_from DATE NOT NULL,
 valid_to DATE NOT NULL,
 PRIMARY KEY(semester,version,audience)
);

-- 6. 通识选修：在校总要求与阶段性检查分开维护。
CREATE TABLE IF NOT EXISTS general_rule (
 semester VARCHAR(20) NOT NULL,
 version VARCHAR(32) NOT NULL,
 education_level VARCHAR(16) NOT NULL,
 total_credits DOUBLE NOT NULL COMMENT '在校总要求',
 source_url VARCHAR(255) NOT NULL,
 paragraph VARCHAR(120) NOT NULL,
 excerpt VARCHAR(800) NOT NULL,
 reviewer VARCHAR(50) NOT NULL,
 published BOOLEAN NOT NULL DEFAULT FALSE,
 valid_from DATE NOT NULL,
 valid_to DATE NOT NULL,
 PRIMARY KEY(semester,version,education_level)
);
CREATE TABLE IF NOT EXISTS general_checkpoint (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 semester VARCHAR(20) NOT NULL,
 version VARCHAR(32) NOT NULL,
 education_level VARCHAR(16) NOT NULL,
 enroll_year CHAR(4) NOT NULL,
 required_credits DOUBLE NOT NULL COMMENT '阶段应修量',
 cutoff_semester VARCHAR(20) NOT NULL COMMENT '按此学期末的有效成绩核算',
 source_url VARCHAR(255) NOT NULL,
 paragraph VARCHAR(120) NOT NULL,
 excerpt VARCHAR(800) NOT NULL,
 reviewer VARCHAR(50) NOT NULL,
 published BOOLEAN NOT NULL DEFAULT FALSE,
 UNIQUE KEY uk_gc(semester,version,education_level,enroll_year)
);
-- 补选窗口：停开补选与错过首轮分别建窗口；过期即关闭入口。
CREATE TABLE IF NOT EXISTS selection_window (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 semester VARCHAR(20) NOT NULL,
 name VARCHAR(60) NOT NULL,
 kind VARCHAR(24) NOT NULL COMMENT 'CANCEL_MAKEUP 停开补选; LATE_FIRST_ROUND 错过首轮',
 opens_at DATETIME NOT NULL,
 closes_at DATETIME NOT NULL,
 source_url VARCHAR(255) NOT NULL,
 paragraph VARCHAR(120) NOT NULL,
 excerpt VARCHAR(800) NOT NULL,
 reviewer VARCHAR(50) NOT NULL,
 published BOOLEAN NOT NULL DEFAULT FALSE,
 UNIQUE KEY uk_window(semester,name)
);
-- 当期首轮核对名单，按通知窗口导入。无确认记录不推断错过首轮。
CREATE TABLE IF NOT EXISTS missed_round_roster (
 window_id BIGINT NOT NULL, student_id BIGINT NOT NULL,
 reviewer VARCHAR(50) NOT NULL, confirmed_at DATETIME NOT NULL,
 PRIMARY KEY(window_id,student_id)
);
-- 停开记录：保留原选课记录，仅改状态并留痕。
CREATE TABLE IF NOT EXISTS course_cancel (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 course_id BIGINT NOT NULL,
 semester VARCHAR(20) NOT NULL,
 cancelled_at DATETIME NOT NULL,
 reason VARCHAR(200) NOT NULL,
 reviewer VARCHAR(50) NOT NULL,
 UNIQUE KEY uk_cancel(course_id)
);
-- 停开补选/错过首轮补选的办理记录与回执。幂等键绑定学生与请求内容。
-- 学籍尚未绑定账号时留存待补发对象，停开与通知资格分开处理。
CREATE TABLE IF NOT EXISTS pending_cancel_notice (
 course_id BIGINT NOT NULL, student_id BIGINT NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(course_id,student_id)
);
CREATE TABLE IF NOT EXISTS makeup_request (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 receipt_no VARCHAR(32) NOT NULL,
 student_id BIGINT NOT NULL,
 window_id BIGINT NOT NULL,
 kind VARCHAR(24) NOT NULL,
 cancelled_course_id BIGINT NULL,
 target_course_id BIGINT NOT NULL,
 idempotency_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 body_hash CHAR(64) NOT NULL,
 status VARCHAR(16) NOT NULL COMMENT 'DONE/FAILED',
 detail_json JSON NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uk_receipt(receipt_no),
 UNIQUE KEY uk_idem(student_id,idempotency_key,status)
);
