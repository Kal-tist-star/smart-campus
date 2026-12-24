-- 仅用于已核准规则的新学期，按当前连接传入 @term。先备份，存量学期需要先核对已有课次。
START TRANSACTION;
INSERT IGNORE INTO teaching_day(semester,actual_date,version)
WITH RECURSIVE days AS (SELECT 0 n UNION ALL SELECT n+1 FROM days WHERE n<209)
SELECT DISTINCT semester,DATE_ADD(monday,INTERVAL n DAY),1 FROM campus_term JOIN days ON n<weeks*7 WHERE semester=@term;
INSERT INTO teaching_session(course_id,actual_date,section,room,active)
 SELECT course_id,source_date,section,room,1 FROM source_lesson WHERE semester=@term;
INSERT INTO session_origin(course_id,actual_date,section,campus,source_date)
 SELECT course_id,source_date,section,campus,source_date FROM source_lesson WHERE semester=@term;
COMMIT;
