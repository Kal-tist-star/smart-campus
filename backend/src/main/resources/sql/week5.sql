-- =====================================================
-- 第5周:AI 对话历史与用量统计
-- 记录每次智能问答的服务商/模型/耗时/token,为本地与云端
-- 大模型对比实验(论文第5章)提供自动化数据。
-- =====================================================
USE smart_campus;

CREATE TABLE IF NOT EXISTS ai_chat_log (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '日志ID',
  username          VARCHAR(50)  NOT NULL COMMENT '提问用户(学号/工号)',
  provider          VARCHAR(20)  NOT NULL COMMENT '大模型服务商:ollama/deepseek',
  model             VARCHAR(50)  DEFAULT NULL COMMENT '模型名',
  question          TEXT         COMMENT '用户问题',
  answer            MEDIUMTEXT   COMMENT 'AI回答',
  tool_used         VARCHAR(100) DEFAULT NULL COMMENT '使用的工具(如 get_my_gpa),无则NULL',
  duration_ms       INT          DEFAULT NULL COMMENT '耗时(毫秒)',
  prompt_tokens     INT          DEFAULT 0 COMMENT '输入token数',
  completion_tokens INT          DEFAULT 0 COMMENT '输出token数',
  total_tokens      INT          DEFAULT 0 COMMENT '总token数',
  create_time       DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '提问时间',
  KEY idx_username (username),
  KEY idx_provider (provider),
  KEY idx_create_time (create_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='AI问答历史与用量统计';
