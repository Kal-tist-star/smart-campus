-- ============================================================================
-- 任务11：写操作执行前/后快照审计（功能B）DDL 存档
-- 适用于隔离演示数据库 smart_campus。
-- 说明：
--   ai_chat_log 增加 before_snapshot / after_snapshot 两个 TEXT(JSON) 列。
--   L1（退课/补选）/ L2（请假/调课）写操作由 ApprovalSnapshotService 在
--   ApprovalHandler 执行前后采集实体状态写入，用于事故回溯与人工补偿。
--   只读问答（L0）不写这两列，保持 NULL。
-- 幂等：用 information_schema 判断后再 ALTER，重复执行不报错（MySQL 5.7/8.0 通用）。
-- ============================================================================

USE `smart_campus`;

DROP PROCEDURE IF EXISTS `sp_week11_add_snapshot_columns`;
DELIMITER $$
CREATE PROCEDURE `sp_week11_add_snapshot_columns`()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_chat_log'
                     AND COLUMN_NAME = 'before_snapshot') THEN
        ALTER TABLE `ai_chat_log`
            ADD COLUMN `before_snapshot` TEXT NULL
            COMMENT '执行前快照(JSON)：L1/L2 写操作进入 handler 前采集的实体状态'
            AFTER `total_tokens`;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_chat_log'
                     AND COLUMN_NAME = 'after_snapshot') THEN
        ALTER TABLE `ai_chat_log`
            ADD COLUMN `after_snapshot` TEXT NULL
            COMMENT '执行后快照(JSON)：写操作完成后同一实体的状态，与 before_snapshot 成对'
            AFTER `before_snapshot`;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_chat_log'
                     AND INDEX_NAME = 'idx_tool_create') THEN
        ALTER TABLE `ai_chat_log` ADD KEY `idx_tool_create` (`tool_used`, `create_time`);
    END IF;
END$$
DELIMITER ;

CALL `sp_week11_add_snapshot_columns`();
DROP PROCEDURE IF EXISTS `sp_week11_add_snapshot_columns`;

-- ----------------------------------------------------------------------------
-- 自检（应输出 2 个字段 + 1 个索引）
-- ----------------------------------------------------------------------------
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_chat_log'
  AND COLUMN_NAME IN ('before_snapshot', 'after_snapshot');

SELECT INDEX_NAME, COLUMN_NAME
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_chat_log'
  AND INDEX_NAME = 'idx_tool_create';
