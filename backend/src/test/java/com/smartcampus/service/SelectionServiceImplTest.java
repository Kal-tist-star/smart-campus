package com.smartcampus.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.mapper.CourseMapper;
import com.smartcampus.mapper.SelectionMapper;
import com.smartcampus.mapper.StudentMapper;
import com.smartcampus.service.impl.SelectionServiceImpl;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * SelectionServiceImpl 纯单元测试（Mockito 打桩，不连数据库）。
 *
 * 覆盖选课/退课的真实业务规则（以现有实现为准）：
 * - 选课前锁定学生行（FOR UPDATE）串行化并发
 * - 课程存在性、学期限制（只操作当前学期课程）
 * - 容量校验 + 数据库 CAS 原子扣减（selected_count < capacity）
 * - 重复选课校验 + 唯一索引兜底
 * - 时间冲突校验（复用 ScheduleUtils 的节次区间交集判断）
 * - 学分上限 30（历史学期已修课程不计入）
 * - 补选越权（allowOverCapacity）跳过容量但仍校验重复
 * - 退课：未选不可退、已录成绩不可退、退课后容量回补
 * - 退课是软删（status 置 0，记录保留），并发退课 CAS 影响 0 行 → 拒绝且绝不回补容量
 * - 已退的课可以重新选：原地复活同一条记录，不新增行（uk_student_course 约束）
 */
class SelectionServiceImplTest {

    private static final Long STUDENT_ID = 1L;
    private static final Long COURSE_ID = 200L;
    private static final String SEMESTER = "2026-2027-1";

    private CourseService courseService;
    private CourseMapper courseMapper;
    private StudentMapper studentMapper;
    private SelectionMapper selectionMapper;
    private SelectionServiceImpl service;

    @BeforeEach
    void setUp() {
        courseService = mock(CourseService.class);
        courseMapper = mock(CourseMapper.class);
        studentMapper = mock(StudentMapper.class);
        selectionMapper = mock(SelectionMapper.class);

        service = new SelectionServiceImpl(courseService, courseMapper, studentMapper,
                new CurrentSemester(SEMESTER));
        // ServiceImpl 的 save/count/list/getOne/removeById 都走 baseMapper 字段，
        // 纯单测下用反射注入 mock 的 SelectionMapper
        ReflectionTestUtils.setField(service, "baseMapper", selectionMapper);
        // removeById 内部无条件读取 TableInfo（无 MyBatis 上下文时为 null 会 NPE），手工注册
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        assistant.setCurrentNamespace("test.SelectionMapper");
        TableInfoHelper.initTableInfo(assistant, Selection.class);
    }

    // ---------- 选课 ----------

    @Test
    void select_success_locks_student_row_and_cas_increments_capacity() {
        stubSelectableCourse(currentCourse());

        service.selectCourse(STUDENT_ID, COURSE_ID);

        // 学生行锁在业务校验前执行（串行化同一学生的并发选课）
        verify(studentMapper).selectOne(any(Wrapper.class));
        // 容量扣减是 CAS 自增 SQL：selected_count = selected_count + 1
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<Course>> updateCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(courseMapper).update(isNull(), updateCaptor.capture());
        assertEquals("selected_count = selected_count + 1", updateCaptor.getValue().getSqlSet());
        // 选课记录落库：status=1、scoreType=normal
        ArgumentCaptor<Selection> insertCaptor = ArgumentCaptor.forClass(Selection.class);
        verify(selectionMapper).insert(insertCaptor.capture());
        Selection saved = insertCaptor.getValue();
        assertEquals(STUDENT_ID, saved.getStudentId());
        assertEquals(COURSE_ID, saved.getCourseId());
        assertEquals(1, saved.getStatus());
        assertEquals("normal", saved.getScoreType());
    }

    @Test
    void select_rejects_when_course_does_not_exist() {
        when(courseService.getById(COURSE_ID)).thenReturn(null);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("课程不存在", ex.getMessage());
        verify(courseMapper, never()).update(any(), any());
        verify(selectionMapper, never()).insert(any(Selection.class));
    }

    @Test
    void select_rejects_course_not_in_current_semester() {
        Course historical = course(COURSE_ID, "高等数学", 4.0, "周一1-2节", 30, "2025-2026-2", 5);
        when(courseService.getById(COURSE_ID)).thenReturn(historical);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("只能选择当前学期（" + SEMESTER + "）的课程", ex.getMessage());
        verify(courseMapper, never()).update(any(), any());
        verify(selectionMapper, never()).insert(any(Selection.class));
    }

    @Test
    void select_rejects_when_capacity_full() {
        // 已选人数 >= 容量：预检查直接拒绝
        Course full = course(COURSE_ID, "数据结构", 3.0, "周二3-4节", 30, SEMESTER, 30);
        when(courseService.getById(COURSE_ID)).thenReturn(full);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("课程容量已满", ex.getMessage());
        verify(courseMapper, never()).update(any(), any());
        verify(selectionMapper, never()).insert(any(Selection.class));
    }

    @Test
    void select_rejects_duplicate_selection() {
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("已选过该课程", ex.getMessage());
        verify(courseMapper, never()).update(any(), any());
        verify(selectionMapper, never()).insert(any(Selection.class));
    }

    @Test
    void select_rejects_schedule_conflict_with_selected_course() {
        // 已选「高等数学」周一1-2节，目标课程周一1-3节：节次区间有交集，判冲突
        Course math = course(100L, "高等数学", 4.0, "周一1-2节", 30, SEMESTER, 5);
        Course target = course(COURSE_ID, "数据结构", 3.0, "周一1-3节", 30, SEMESTER, 5);
        when(courseService.getById(COURSE_ID)).thenReturn(target);
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);
        when(selectionMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(selection(11L, STUDENT_ID, 100L, null)));
        // T-2.5：既选课程改为批量 listByIds 取回（原先是逐条 getById）
        when(courseService.listByIds(any())).thenReturn(List.of(math));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("与已选课程「高等数学」时间冲突", ex.getMessage());
        verify(courseMapper, never()).update(any(), any());
        verify(selectionMapper, never()).insert(any(Selection.class));
    }

    @Test
    void select_rejects_when_credit_over_30_limit() {
        // 本学期已修 28 学分，再选 3 学分课程 = 31 > 上限 30
        Course heavy = course(100L, "毕业实习", 28.0, null, 30, SEMESTER, 5);
        Course target = course(COURSE_ID, "数据结构", 3.0, "周二3-4节", 30, SEMESTER, 5);
        when(courseService.getById(COURSE_ID)).thenReturn(target);
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);
        when(selectionMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(selection(11L, STUDENT_ID, 100L, null)));
        when(courseService.listByIds(any())).thenReturn(List.of(heavy));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("超出学分上限(30学分)", ex.getMessage());
        verify(courseMapper, never()).update(any(), any());
        verify(selectionMapper, never()).insert(any(Selection.class));
    }

    @Test
    void select_historical_semester_courses_do_not_count_into_credit_limit() {
        // 历史学期（2025-2026-2）已修 28 学分不计入本学期上限，3 学分课程可选
        Course historical = course(100L, "高等数学", 28.0, null, 30, "2025-2026-2", 5);
        Course target = currentCourse();
        when(courseService.getById(COURSE_ID)).thenReturn(target);
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);
        when(selectionMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(selection(11L, STUDENT_ID, 100L, null)));
        when(courseService.listByIds(any())).thenReturn(List.of(historical));
        when(courseMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(selectionMapper.insert(any(Selection.class))).thenReturn(1);

        service.selectCourse(STUDENT_ID, COURSE_ID);
        verify(selectionMapper).insert(any(Selection.class));
    }

    @Test
    void select_rejects_when_capacity_cas_update_misses_on_concurrency() {
        // 预检查通过（10/30），但 CAS 自增（selected_count < capacity）受并发影响返回 0 → 仍拒绝
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);
        when(selectionMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(courseMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("课程容量已满", ex.getMessage());
        verify(selectionMapper, never()).insert(any(Selection.class));
    }

    @Test
    void select_duplicate_race_caught_by_unique_index() {
        // 两个事务同时通过 count 检查：唯一索引 uk_student_course 使后插入者失败，转为「已选过该课程」
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);
        when(selectionMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(courseMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(selectionMapper.insert(any(Selection.class)))
                .thenThrow(new DuplicateKeyException("uk_student_course"));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("已选过该课程", ex.getMessage());
    }

    @Test
    void select_with_override_allows_full_capacity_course() {
        // 补选审批通过后的越权选入：容量满（30/30）仍可选入，只做容量自增不做限制
        Course full = course(COURSE_ID, "数据结构", 3.0, "周二3-4节", 30, SEMESTER, 30);
        when(courseService.getById(COURSE_ID)).thenReturn(full);
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);
        when(selectionMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(courseMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(selectionMapper.insert(any(Selection.class))).thenReturn(1);

        service.selectCourseWithOverride(STUDENT_ID, COURSE_ID);
        verify(courseMapper).update(isNull(), any(Wrapper.class));
        verify(selectionMapper).insert(any(Selection.class));
    }

    @Test
    void select_with_override_still_rejects_duplicate_selection() {
        // 越权选入只豁免容量，重复选课仍然拒绝
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourseWithOverride(STUDENT_ID, COURSE_ID));
        assertEquals("已选过该课程", ex.getMessage());
    }

    @Test
    void select_when_full_and_already_selected_reports_duplicate_first() {
        // T-0.8a：课程满员(30/30)且该生已选过 → 必须报「已选过该课程」而不是「容量已满」
        Course full = course(COURSE_ID, "数据结构", 3.0, "周二3-4节", 30, SEMESTER, 30);
        when(courseService.getById(COURSE_ID)).thenReturn(full);
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("已选过该课程", ex.getMessage());
        verify(selectionMapper, never()).insert(any(Selection.class));
    }

    @Test
    void select_with_null_capacity_requires_verification() {
        // T-0.8b：capacity 为 NULL 时旧实现 Integer 拆箱 NPE → 需先核实，禁止承诺有位或已满
        Course nullCap = course(COURSE_ID, "数据结构", 3.0, "周二3-4节", null, SEMESTER, 5);
        when(courseService.getById(COURSE_ID)).thenReturn(nullCap);
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.selectCourse(STUDENT_ID, COURSE_ID));
        assertEquals("容量待核实，暂不可选", ex.getMessage());
        verify(courseMapper, never()).update(any(), any());
    }

    // ---------- 退课 ----------

    @Test
    void drop_success_removes_selection_and_gives_capacity_back() {
        Selection selection = selection(11L, STUDENT_ID, COURSE_ID, null);
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(selection);
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        service.dropCourse(STUDENT_ID, COURSE_ID);

        // 按选课记录 ID 更新状态（软删，不物理删除）
        verify(selectionMapper).update(isNull(), any(Wrapper.class));
        // 容量回补：selected_count = GREATEST(selected_count - 1, 0)
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<Course>> updateCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(courseMapper).update(isNull(), updateCaptor.capture());
        assertEquals("selected_count = GREATEST(selected_count - 1, 0)",
                updateCaptor.getValue().getSqlSet());
    }

    @Test
    void drop_rejects_when_student_has_no_such_selection() {
        // 未选该课 / 退别人的课：按 (studentId, courseId) 组合查不到选课记录即拒绝
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.dropCourse(999L, COURSE_ID));
        assertEquals("未选该课程", ex.getMessage());
        verify(selectionMapper, never()).update(any(), any());
        verify(courseMapper, never()).update(any(), any());
    }

    @Test
    void drop_rejects_when_course_does_not_exist() {
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));
        when(courseService.getById(COURSE_ID)).thenReturn(null);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.dropCourse(STUDENT_ID, COURSE_ID));
        assertEquals("课程不存在", ex.getMessage());
        verify(selectionMapper, never()).update(any(), any());
    }

    @Test
    void drop_rejects_course_not_in_current_semester() {
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));
        Course historical = course(COURSE_ID, "高等数学", 4.0, "周一1-2节", 30, "2025-2026-2", 5);
        when(courseService.getById(COURSE_ID)).thenReturn(historical);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.dropCourse(STUDENT_ID, COURSE_ID));
        assertEquals("只能退当前学期（" + SEMESTER + "）的课程", ex.getMessage());
        verify(selectionMapper, never()).update(any(), any());
        verify(courseMapper, never()).update(any(), any());
    }

    @Test
    void drop_rejects_when_removeById_affects_zero_rows_under_concurrency() {
        // 并发退课：两个事务同时通过前置 getOne 检查，后提交者的 DELETE 影响 0 行 → 仍拒绝（口径同「未选该课程」）
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.dropCourse(STUDENT_ID, COURSE_ID));
        assertEquals("未选该课程", ex.getMessage());
        verify(courseMapper, never()).update(any(), any());
    }

    @Test
    void drop_zero_row_delete_never_touches_capacity_mapper() {
        // removeById 返回 false：容量回补的 mapper 调用必须从未发生（无任何交互），否则并发下容量被重复扣减
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        assertThrows(RuntimeException.class, () -> service.dropCourse(STUDENT_ID, COURSE_ID));
        verifyNoInteractions(courseMapper);
    }

    @Test
    void drop_rejects_when_score_already_recorded() {
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, new BigDecimal("88")));
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.dropCourse(STUDENT_ID, COURSE_ID));
        assertEquals("《数据结构》已录入成绩，不能退课", ex.getMessage());
        verify(selectionMapper, never()).update(any(), any());
        verify(courseMapper, never()).update(any(), any());
    }

    @Test
    void drop_marks_status_zero_and_keeps_the_row() {
        // 退课是软删：UPDATE selection SET status=0，行保留（可追溯「退过这门课」）
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        service.dropCourse(STUDENT_ID, COURSE_ID);

        verify(selectionMapper, never()).deleteById(any(Serializable.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<Selection>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(selectionMapper).update(isNull(), captor.capture());
        String sqlSet = String.valueOf(captor.getValue().getSqlSet());
        assertTrue(sqlSet.contains("status"), "退课应更新 status，实际 sqlSet=" + sqlSet);
    }

    @Test
    void select_revives_dropped_selection_instead_of_inserting() {
        // 已退的课再选：原地复活同一条记录（uk_student_course 不允许同一门课两条）
        Selection dropped = selection(11L, STUDENT_ID, COURSE_ID, null);
        dropped.setStatus(Selection.STATUS_DROPPED);
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(dropped);
        when(selectionMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(courseMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(selectionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        service.selectCourse(STUDENT_ID, COURSE_ID);

        verify(selectionMapper, never()).insert(any(Selection.class));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<Selection>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(selectionMapper).update(isNull(), captor.capture());
        String sqlSet = String.valueOf(captor.getValue().getSqlSet());
        assertTrue(sqlSet.contains("status"), "复活应把 status 改回在修，实际 sqlSet=" + sqlSet);
    }

    // ---------- 成绩录入 ----------

    @Test
    void enter_score_rejects_unknown_selection() {
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.enterScore(404L, new BigDecimal("90"), "normal"));
        assertEquals("选课记录不存在或已退课", ex.getMessage());
        verify(selectionMapper, never()).updateById(any(Selection.class));
    }

    @Test
    void enter_score_rejects_score_out_of_range() {
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.enterScore(11L, new BigDecimal("101"), "normal"));
        assertEquals("成绩必须在 0 到 100 之间", ex.getMessage());
        verify(selectionMapper, never()).updateById(any(Selection.class));
    }

    @Test
    void enter_score_rejects_overwriting_recorded_score() {
        // T-0.9：已录 88 分，再录 95 分必须拒绝，不得静默覆盖
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, new BigDecimal("88")));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.enterScore(11L, new BigDecimal("95"), "normal"));
        assertTrue(ex.getMessage().contains("未开放自助改分"), ex.getMessage());
        verify(selectionMapper, never()).updateById(any(Selection.class));
    }

    @Test
    void enter_score_same_score_is_idempotent() {
        // 同分同类型重复提交（网络重试/双击）视为幂等，不再报错也不再写库
        Selection existing = selection(11L, STUDENT_ID, COURSE_ID, new BigDecimal("88.00"));
        existing.setScoreType("normal");
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(existing);

        service.enterScore(11L, new BigDecimal("88"), "normal");

        verify(selectionMapper, never()).updateById(any(Selection.class));
    }

    @Test
    void enter_score_rejects_when_row_deleted_after_lock() {
        // T-0.10：加锁读到记录后仍被并发删除，UPDATE 影响 0 行 → 报错回滚，绝不当作成功
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));
        when(selectionMapper.updateById(any(Selection.class))).thenReturn(0);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.enterScore(11L, new BigDecimal("90"), "normal"));
        assertEquals("选课记录已不存在，成绩录入失败", ex.getMessage());
    }

    @Test
    void enter_score_persists_score_and_type_when_row_present() {
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));
        when(selectionMapper.updateById(any(Selection.class))).thenReturn(1);

        service.enterScore(11L, new BigDecimal("90"), "retake");

        ArgumentCaptor<Selection> captor = ArgumentCaptor.forClass(Selection.class);
        verify(selectionMapper).updateById(captor.capture());
        assertEquals(0, new BigDecimal("90").compareTo(captor.getValue().getScore()));
        assertEquals("retake", captor.getValue().getScoreType());
    }

    // ---------- 锁语义 / GPA 查询 ----------

    @Test
    void drop_locks_selection_row_for_update() {
        // T-0.10：退课查询必须带 FOR UPDATE，才能与 enterScore 的行锁互斥
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean()))
                .thenReturn(selection(11L, STUDENT_ID, COURSE_ID, null));
        when(courseService.getById(COURSE_ID)).thenReturn(currentCourse());
        when(selectionMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        service.dropCourse(STUDENT_ID, COURSE_ID);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<Selection>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(selectionMapper).selectOne(captor.capture(), anyBoolean());
        String lastSql = String.valueOf(
                ReflectionTestUtils.getField(captor.getValue(), "lastSql"));
        assertTrue(lastSql.toUpperCase().contains("FOR UPDATE"),
                "退课查询应带 FOR UPDATE，实际 lastSql=" + lastSql);
    }

    @Test
    void gpa_batch_loads_courses_instead_of_per_row_queries() {
        // T-2.5：两条选课只做一次 listByIds，不再逐条 getById
        when(selectionMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                selection(11L, STUDENT_ID, 100L, new BigDecimal("90")),
                selection(12L, STUDENT_ID, 101L, new BigDecimal("80"))));
        when(courseService.listByIds(any())).thenReturn(List.of(
                course(100L, "高等数学", 4.0, null, 30, SEMESTER, 5),
                course(101L, "数据结构", 2.0, null, 30, SEMESTER, 5)));

        double gpa = service.getGpa(STUDENT_ID);

        // (4.0 × 4 + 3.0 × 2) / 6 ≈ 3.6667
        assertEquals(3.6667, gpa, 0.001);
        verify(courseService).listByIds(any());
        verify(courseService, never()).getById(any());
    }

    // ---------- 打桩与构造辅助 ----------

    /** 目标课程正常可选的完整链路：预检查通过 + CAS 自增成功 + 插入成功 */
    private void stubSelectableCourse(Course course) {
        when(courseService.getById(COURSE_ID)).thenReturn(course);
        // 查重取「同一门课的那一条」：没有记录即首次选课，走 insert
        when(selectionMapper.selectOne(any(Wrapper.class), anyBoolean())).thenReturn(null);
        when(selectionMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
        when(courseMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(selectionMapper.insert(any(Selection.class))).thenReturn(1);
    }

    private Course currentCourse() {
        return course(COURSE_ID, "数据结构", 3.0, "周二3-4节", 30, SEMESTER, 10);
    }

    private Course course(Long id, String name, Double credit, String scheduleTime,
                          Integer capacity, String semester, Integer selectedCount) {
        Course c = new Course();
        c.setId(id);
        c.setName(name);
        c.setCredit(credit);
        c.setScheduleTime(scheduleTime);
        c.setCapacity(capacity);
        c.setSemester(semester);
        c.setSelectedCount(selectedCount);
        return c;
    }

    private Selection selection(Long id, Long studentId, Long courseId, BigDecimal score) {
        Selection s = new Selection();
        s.setId(id);
        s.setStudentId(studentId);
        s.setCourseId(courseId);
        s.setScore(score);
        s.setStatus(Selection.STATUS_ACTIVE);
        return s;
    }
}
