-- =====================================================
-- 第4周:AI 问答模块 —— RAG 知识库向量存储
-- 说明:知识库采用"bge-m3 嵌入(Ollama) + MySQL 存储 + 服务端余弦相似度检索"
--      的轻量向量检索方案,替代依赖原生二进制库的 Chroma(本机环境兼容问题,
--      详见论文对比说明)。
-- =====================================================
USE smart_campus;

CREATE TABLE IF NOT EXISTS kb_chunk (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '片段ID',
  title       VARCHAR(255)  NOT NULL COMMENT '片段标题(文档章节/教务公告标题)',
  source      VARCHAR(255)  NOT NULL COMMENT '来源(kb/文件名.md 或 notice)',
  content     TEXT          NOT NULL COMMENT '片段文本内容',
  embedding   TEXT          NOT NULL COMMENT 'bge-m3 嵌入向量(1024维,JSON数组文本,用于余弦相似度计算)',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '入库时间',
  KEY idx_source (source)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='知识库文本片段与向量';
