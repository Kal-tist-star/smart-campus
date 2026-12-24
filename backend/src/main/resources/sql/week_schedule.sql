-- =====================================================
-- 课表排课数据：为现有课程补填 weekday / section_start / section_end / classroom
-- 可重复执行（UPDATE 幂等）
-- =====================================================
USE smart_campus;

-- 确保 course 表有 weekday / section_start / section_end / classroom 列
-- （week3 只加了 schedule_time；这几列在后续 Alter 中加入）
SET @has_weekday := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = 'smart_campus' AND table_name = 'course' AND column_name = 'weekday');
SET @ddl1 := IF(@has_weekday = 0,
  'ALTER TABLE course ADD COLUMN weekday INT DEFAULT NULL COMMENT ''星期(1=周一...7=周日)''',
  'SELECT 1');
PREPARE s FROM @ddl1; EXECUTE s; DEALLOCATE PREPARE s;

SET @has_ss := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = 'smart_campus' AND table_name = 'course' AND column_name = 'section_start');
SET @ddl2 := IF(@has_ss = 0,
  'ALTER TABLE course ADD COLUMN section_start INT DEFAULT NULL COMMENT ''开始节次''',
  'SELECT 1');
PREPARE s FROM @ddl2; EXECUTE s; DEALLOCATE PREPARE s;

SET @has_se := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = 'smart_campus' AND table_name = 'course' AND column_name = 'section_end');
SET @ddl3 := IF(@has_se = 0,
  'ALTER TABLE course ADD COLUMN section_end INT DEFAULT NULL COMMENT ''结束节次''',
  'SELECT 1');
PREPARE s FROM @ddl3; EXECUTE s; DEALLOCATE PREPARE s;

SET @has_cr := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = 'smart_campus' AND table_name = 'course' AND column_name = 'classroom');
SET @ddl4 := IF(@has_cr = 0,
  'ALTER TABLE course ADD COLUMN classroom VARCHAR(50) DEFAULT NULL COMMENT ''上课教室''',
  'SELECT 1');
PREPARE s FROM @ddl4; EXECUTE s; DEALLOCATE PREPARE s;

-- -------------------------------------------------------
-- 为 2026-2027-1 学期现有课程补填排课字段
-- schedule_time 格式: "周X第N-M节" (与 ScheduleUtils.parseSchedule 对齐)
-- -------------------------------------------------------

-- 高等数学：周一 第1-2节，教学楼A101
UPDATE course SET weekday=1, section_start=1, section_end=2,
  classroom='教学楼A101', schedule_time='周一第1-2节'
WHERE name='高等数学' AND semester='2026-2027-1';

-- 大学英语：周二 第3-4节，外语楼B201
UPDATE course SET weekday=2, section_start=3, section_end=4,
  classroom='外语楼B201', schedule_time='周二第3-4节'
WHERE name='大学英语' AND semester='2026-2027-1';

-- 数据结构：周三 第5-6节，教学楼C302
UPDATE course SET weekday=3, section_start=5, section_end=6,
  classroom='教学楼C302', schedule_time='周三第5-6节'
WHERE name='数据结构' AND semester='2026-2027-1';

-- 人工智能导论：周四 第7-8节，实验楼D401
UPDATE course SET weekday=4, section_start=7, section_end=8,
  classroom='实验楼D401', schedule_time='周四第7-8节'
WHERE name='人工智能导论' AND semester='2026-2027-1';

-- 离散数学：周五 第1-2节，教学楼A203
UPDATE course SET weekday=5, section_start=1, section_end=2,
  classroom='教学楼A203', schedule_time='周五第1-2节'
WHERE name='离散数学' AND semester='2026-2027-1';

-- 计算机网络（如存在）：周二 第1-2节，实验楼D201
UPDATE course SET weekday=2, section_start=1, section_end=2,
  classroom='实验楼D201', schedule_time='周二第1-2节'
WHERE name='计算机网络' AND semester='2026-2027-1';

-- 操作系统（如存在）：周四 第3-4节，教学楼B301
UPDATE course SET weekday=4, section_start=3, section_end=4,
  classroom='教学楼B301', schedule_time='周四第3-4节'
WHERE name='操作系统' AND semester='2026-2027-1';

-- 线性代数（如存在）：周三 第1-2节，教学楼A102
UPDATE course SET weekday=3, section_start=1, section_end=2,
  classroom='教学楼A102', schedule_time='周三第1-2节'
WHERE name='线性代数' AND semester='2026-2027-1';

-- 概率论（如存在）：周一 第5-6节，教学楼A301
UPDATE course SET weekday=1, section_start=5, section_end=6,
  classroom='教学楼A301', schedule_time='周一第5-6节'
WHERE name LIKE '%概率%' AND semester='2026-2027-1';

-- 物理（如存在）：周五 第3-4节，实验楼E101
UPDATE course SET weekday=5, section_start=3, section_end=4,
  classroom='实验楼E101', schedule_time='周五第3-4节'
WHERE name LIKE '%物理%' AND semester='2026-2027-1';

-- 并发测试课程补填（方便测试课表页不报错）
UPDATE course SET weekday=5, section_start=5, section_end=6,
  classroom='机房F101', schedule_time='周五第5-6节'
WHERE name='并发测试课程A(容量1)' AND semester='2026-2027-1';

UPDATE course SET weekday=5, section_start=7, section_end=8,
  classroom='机房F102', schedule_time='周五第7-8节'
WHERE name='并发测试课程B(容量2)' AND semester='2026-2027-1';

-- 验证
SELECT id, name, weekday, section_start, section_end, classroom, schedule_time, semester
FROM course WHERE semester='2026-2027-1' ORDER BY weekday, section_start;

SELECT 'week_schedule done' AS result;
