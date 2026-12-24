-- ============================================================================
-- 任务9：学业预警系统 DDL 存档
-- 公开版：仅创建隔离演示库表结构。
-- 说明：warning 表独立于 notification，按 (student_id, semester) 幂等；
--       notification 只承担"提醒辅导员"的派生动作，type='WARNING'、related_type='warning'。
-- ============================================================================

CREATE TABLE IF NOT EXISTS `warning` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT,
  `student_id`  BIGINT       NOT NULL COMMENT '学生ID，指向 student.id',
  `gpa`         DECIMAL(4,2) DEFAULT NULL COMMENT '加权绩点，两位小数',
  `fail_count`  INT          NOT NULL DEFAULT 0 COMMENT '挂科门数(score<60)',
  `content`     VARCHAR(600) DEFAULT NULL COMMENT '个性化预警文案(LLM/本地模板)',
  `semester`    VARCHAR(32)  DEFAULT NULL COMMENT '学期，如 2026-2027-1',
  `notified`    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已推送站内通知',
  `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '最近一次检测时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_student_semester` (`student_id`, `semester`),
  KEY `idx_student` (`student_id`),
  KEY `idx_semester` (`semester`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学业预警记录';

-- ----------------------------------------------------------------------------
