CREATE TABLE IF NOT EXISTS attendance (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    student_id BIGINT NOT NULL COMMENT '学生ID',
    course_id BIGINT NOT NULL COMMENT '课程ID',
    attend_date DATE NOT NULL COMMENT '上课日期',
    section VARCHAR(20) COMMENT '节次，如 1-2',
    status VARCHAR(20) NOT NULL DEFAULT 'present' COMMENT 'present/absent/leave',
    remark VARCHAR(200),
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_student_course_date_section (student_id, course_id, attend_date, section),
    KEY idx_course_date (course_id, attend_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考勤记录';