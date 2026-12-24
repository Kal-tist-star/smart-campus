-- 第 10 周：退课改为软删（status=1 在修 / 0 已退），存量数据校准
-- 可重复执行；不改表结构（status 列在 week3 建表时已存在，默认 1）
-- 语义：退课不删行，只把 status 置 0；已选人数/学分/成绩/名单统计一律只认 status=1

SET NAMES utf8mb4;
USE smart_campus;

-- 1) 历史数据兜底：status 为空视为在修
UPDATE selection SET status = 1 WHERE status IS NULL;

-- 2) 已选人数按「在修」记录重算，消除历史物理删除留下的偏差
UPDATE course c
SET c.selected_count = (
    SELECT COUNT(*) FROM selection s WHERE s.course_id = c.id AND s.status = 1
);

-- 3) 可选：列出每门课的退课人数，便于答辩演示「退课留痕」
-- SELECT c.name, c.selected_count AS active,
--        (SELECT COUNT(*) FROM selection s WHERE s.course_id = c.id AND s.status = 0) AS dropped
-- FROM course c ORDER BY dropped DESC;
