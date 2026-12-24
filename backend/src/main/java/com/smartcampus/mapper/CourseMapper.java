package com.smartcampus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartcampus.entity.Course;

import java.util.List;
import org.apache.ibatis.annotations.Select;

public interface CourseMapper extends BaseMapper<Course> {
    @Select("select id from course where id=#{id} for update")
    Long lockOffering(long id);

    @Select("select course_id from course_cancel where course_id=#{id} for update")
    java.util.Optional<Long> lockedCancellation(long id);

    @Select("select course_id from course_cancel where semester=#{semester}")
    List<Long> cancelled(String semester);

    record Session(long courseId, java.time.LocalDate date, String section, boolean active) {}

    @Select("""
        <script>
        select course_id,actual_date,section,active from teaching_session
        where course_id in
        <foreach collection="list" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    List<Session> sessions(List<Long> ids);

}
