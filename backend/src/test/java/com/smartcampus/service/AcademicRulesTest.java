package com.smartcampus.service;

import com.smartcampus.ai.RevocabilityLevel;
import com.smartcampus.ai.ToolDef;
import com.smartcampus.config.CurrentSemester;
import com.smartcampus.mapper.*;
import com.smartcampus.service.AcademicRules.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.*;

import static com.smartcampus.service.AcademicRules.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 阶段 D 制度口径的纯逻辑核对：每条对应设计方案 05、06 节的一项验收。 */
class AcademicRulesTest {
    private final PlanCourse ds = new PlanCourse("CS201", "数据结构", "MAJ_REQ", "REQUIRED_MAJOR", 3, "2025-2026-1", true);
    private final PlanCourse os = new PlanCourse("CS301", "操作系统", "MAJ_REQ", "REQUIRED_MAJOR", 3, "2026-2027-1", true);
    private final PlanCourse ai = new PlanCourse("CS305", "人工智能导论", "MAJ_ELE", "ELECTIVE_MAJOR", 2, "2026-2027-1", false);
    private final PlanCourse art = new PlanCourse("GE110", "公共艺术鉴赏", "ART", "PUBLIC_ART", 2, "2026-2027-1", false);
    private final PlanCourse ge = new PlanCourse("GE210", "西方哲学史", "GEN_ELE", "GENERAL_ELECTIVE", 2, "2026-2027-1", false);
    private final PlanCourse thesis = new PlanCourse("PR401", "毕业论文", "THESIS", "THESIS", 6, "2026-2027-2", true);
    private final PlanCourse intern = new PlanCourse("PR402", "专业实习", "INTERN", "INTERNSHIP", 2, "2026-2027-2", true);
    private final List<Group> groups = List.of(new Group("MAJ_REQ", "专业必修", "REQUIRED_MAJOR", 6),
            new Group("MAJ_ELE", "专业任选", "ELECTIVE_MAJOR", 2), new Group("ART", "公共艺术", "PUBLIC_ART", 2),
            new Group("GEN_ELE", "通识选修", "GENERAL_ELECTIVE", 2), new Group("THESIS", "毕业论文", "THESIS", 6),
            new Group("INTERN", "实习", "INTERNSHIP", 2));
    private final List<PlanCourse> plan = List.of(ds, os, ai, art, ge, thesis, intern);

    private Attempt normal(String code, double score) { return new Attempt(code, null, "2025-2026-1", "NORMAL", score, null, 1, null); }
    private Attempt retake(String code, double score) { return new Attempt(code, null, "2026-2027-1", "RETAKE", score, null, 2, null); }

    @Test @DisplayName("F05 首次挂科、重修通过：只计一次学分，并保留两次记录")
    void retakePassedCountsOnce() {
        List<Attempt> attempts = List.of(normal("CS201", 42), retake("CS201", 78));
        assertThat(coursePassed(attempts, "CS201")).isTrue();
        assertThat(earned(plan, attempts)).isEqualTo(3);
        assertThat(attemptsOf(attempts, "CS201")).hasSize(2);
    }

    @Test @DisplayName("F05 总学分满足但指定必修仍有缺口：缺口单列，已达标的课程组保留")
    void totalMetButRequiredGapRemains() {
        List<Attempt> attempts = List.of(normal("CS201", 90), retake("CS305", 88), retake("GE110", 95),
                retake("GE210", 95), new Attempt("PR401", "THESIS", "2026-2027-2", "NORMAL", 80.0, true, 3, "学院登记"),
                new Attempt("PR402", "INTERNSHIP", "2026-2027-2", "NORMAL", null, true, 4, "实习鉴定"));
        // 已获 17 学分；若某方案总量恰为 17，总量已达标，但操作系统这门指定必修仍缺失
        double earned = earned(plan, attempts);
        assertThat(earned).isEqualTo(17);
        assertThat(earned >= 17).isTrue();
        assertThat(AcademicRules.status(os, attempts, Set.of(), Set.of())).isEqualTo(MISSING);
        assertThat(groupEarned(plan, "MAJ_REQ", attempts)).isEqualTo(3);
        assertThat(groupEarned(plan, "GEN_ELE", attempts)).isEqualTo(2);
        List<Map<String, Object>> gaps = plan.stream()
                .filter(c -> !PASSED.equals(AcademicRules.status(c, attempts, Set.of(), Set.of())))
                .map(c -> Map.<String, Object>of("name", c.name(), "required", c.required())).toList();
        assertThat(gaps).extracting(g -> g.get("name")).containsExactly("操作系统");
    }

    @Test @DisplayName("F05 同名课程编号不同不能视为同一门课")
    void sameNameDifferentCodeIsDifferentCourse() {
        PlanCourse a = new PlanCourse("X1", "大学英语", "GEN_REQ", "REQUIRED_GENERAL", 2, null, true);
        PlanCourse b = new PlanCourse("X2", "大学英语", "GEN_REQ", "REQUIRED_GENERAL", 2, null, true);
        List<Attempt> attempts = List.of(normal("X1", 88));
        assertThat(coursePassed(attempts, a.code())).isTrue();
        assertThat(coursePassed(attempts, b.code())).isFalse();
        assertThat(AcademicRules.status(b, attempts, Set.of(), Set.of())).isEqualTo(MISSING);
    }

    @Test @DisplayName("F05 转专业课程替代：未认定为待认定并计入待认定学分，认定后计为通过")
    void transferRecognitionPendingThenApproved() {
        Set<String> pending = Set.of("CS201");
        assertThat(AcademicRules.status(ds, List.of(), Set.of(), pending)).isEqualTo(PENDING_RECOGNITION);
        List<Attempt> approved = List.of(new Attempt("CS201", "REQUIRED_MAJOR", null, "EQUIVALENT", null, true, 9,
                "替代认定：原专业课程 → CS201"));
        assertThat(AcademicRules.status(ds, approved, Set.of(), Set.of())).isEqualTo(PASSED);
    }

    @Test @DisplayName("F05 同一学分不得重复分配到多个课程组")
    void duplicateAllocationRejected() {
        List<PlanCourse> bad = List.of(ds, new PlanCourse("CS201", "数据结构", "MAJ_ELE", "ELECTIVE_MAJOR", 3, null, false));
        List<String> errors = validatePlan(bad, groups, Map.of());
        assertThat(errors).anyMatch(e -> e.contains("同一学分不能重复分配"));
        assertThat(validatePlan(plan, groups, Map.of("CS301", List.of("CS201")))).isEmpty();
    }

    @Test @DisplayName("F05 依赖环与方案外依赖禁止发布")
    void dependencyCycleRejected() {
        Map<String, List<String>> cycle = new LinkedHashMap<>();
        cycle.put("CS201", List.of("CS301"));
        cycle.put("CS301", List.of("CS201"));
        assertThat(cycle(cycle)).contains("CS201", "CS301");
        assertThat(validatePlan(plan, groups, cycle)).anyMatch(e -> e.contains("存在环"));
        assertThat(validatePlan(plan, groups, Map.of("CS201", List.of("XX999")))).anyMatch(e -> e.contains("方案外课程"));
        assertThat(cycle(Map.of("CS201", List.of(), "CS301", List.of("CS201")))).isEmpty();
        assertThat(neighbours("CS201", Map.of("CS301", List.of("CS201"))))
                .containsEntry("prerequisites", List.of()).containsEntry("successors", List.of("CS301"));
    }

    @Test @DisplayName("F05 培养方案版本有效期重叠即冲突")
    void versionOverlap() {
        LocalDate f = LocalDate.of(2026, 9, 1);
        assertThat(overlaps(f, f.plusMonths(4), f.plusMonths(4), f.plusMonths(8))).isTrue();
        assertThat(overlaps(f, f.plusMonths(4), f.plusMonths(4).plusDays(1), f.plusMonths(8))).isFalse();
    }

    @Test @DisplayName("F05 论文、实习缺少权威结果时显示待核实，不按在修或缺修推断")
    void practiceNeedsAuthority() {
        assertThat(AcademicRules.status(thesis, List.of(), Set.of(), Set.of())).isEqualTo(UNVERIFIED);
        assertThat(AcademicRules.status(intern, List.of(), Set.of("PR402"), Set.of())).isEqualTo(UNVERIFIED);
        assertThat(AcademicRules.status(thesis, List.of(new Attempt("PR401", "THESIS", "2026-2027-2", "NORMAL", null, true, 1, null)),
                Set.of(), Set.of())).isEqualTo(PASSED);
    }

    @Test @DisplayName("F06 同样四门挂科，2027 届不受门数限制，其他届最多三门")
    void retakeLimitDiffersByGraduateYear() {
        List<RemedyRule> rules = List.of(
                new RemedyRule("重修通知 V1", "2027届毕业生", "GRADUATE_YEAR", "2027", null, Set.of("ELECTIVE_MAJOR", "GENERAL_ELECTIVE"), Set.of("PUBLIC_ART"), "", "", ""),
                new RemedyRule("重修通知 V1", "非2027届在校生", "OTHERS", "2027", 3, Set.of("ELECTIVE_MAJOR", "GENERAL_ELECTIVE"), Set.of("PUBLIC_ART"), "", "", ""));
        List<String> four = List.of("CS201", "CS301", "CS401", "CS402");
        RemedyRule y2027 = match(rules, "2027");
        RemedyRule y2028 = match(rules, "2028");
        assertThat(y2027.maxRetake()).isNull();
        assertThat(overQuota(four, y2027.maxRetake())).isEmpty();
        assertThat(y2028.maxRetake()).isEqualTo(3);
        assertThat(overQuota(four, y2028.maxRetake())).containsExactly("CS402");
        assertThat(match(rules, null)).isNull();
        assertThat(match(List.of(rules.get(1)), "2027")).isNull();
    }

    @Test @DisplayName("F06 专业任选、通识选修不组织重修，公共艺术鉴赏为例外")
    void categoryExclusionsWithException() {
        RemedyRule rule = new RemedyRule("V1", "非2027届在校生", "OTHERS", "2027", 3,
                Set.of("ELECTIVE_MAJOR", "GENERAL_ELECTIVE"), Set.of("PUBLIC_ART"), "", "", "");
        assertThat(retakeOrganized("ELECTIVE_MAJOR", rule)).isFalse();
        assertThat(retakeOrganized("GENERAL_ELECTIVE", rule)).isFalse();
        assertThat(retakeOrganized("PUBLIC_ART", rule)).isTrue();
        assertThat(retakeOrganized("REQUIRED_MAJOR", rule)).isTrue();
        assertThat(retakeOrganized("REQUIRED_MAJOR", null)).isFalse();
    }

    @Test @DisplayName("F06 重修课程无补考：最近一次为重修且未通过")
    void retakeHasNoResit() {
        List<Attempt> failedRetake = List.of(normal("CS201", 40), retake("CS201", 50));
        List<Attempt> failedFirst = List.of(normal("CS201", 40));
        List<Attempt> passedRetake = List.of(normal("CS201", 40), retake("CS201", 75));
        assertThat(retakeFailed(failedRetake, "CS201")).isTrue();
        assertThat(retakeFailed(failedFirst, "CS201")).isFalse();
        assertThat(retakeFailed(passedRetake, "CS201")).isFalse();
    }

    @Test @DisplayName("F07 阶段检查按截止学期取数，之后获得的学分只更新当前进度")
    void stageCheckpointUsesCutoff() {
        List<Attempt> attempts = List.of(
                new Attempt("GE210", "GENERAL_ELECTIVE", "2025-2026-2", "NORMAL", 85.0, null, 1, null),
                new Attempt("GE211", "GENERAL_ELECTIVE", "2026-2027-1", "NORMAL", 90.0, null, 2, null),
                new Attempt("GE212", "GENERAL_ELECTIVE", "2026-2027-1", "NORMAL", 58.0, null, 3, null));
        Map<String, Double> credits = Map.of("GE210", 2.0, "GE211", 2.0, "GE212", 2.0);
        Set<String> stage = passedCodesBy(attempts, GENERAL_ELECTIVE, "2025-2026-2");
        Set<String> total = passedCodesBy(attempts, GENERAL_ELECTIVE, null);
        assertThat(stage).containsExactly("GE210");
        assertThat(total).containsExactly("GE210", "GE211");
        assertThat(creditsOf(stage, credits)).isEqualTo(2);
        assertThat(creditsOf(total, credits)).isEqualTo(4);
        // 同一课程重复通过只计一次
        List<Attempt> twice = List.of(new Attempt("GE210", "GENERAL_ELECTIVE", "2025-2026-2", "NORMAL", 85.0, null, 1, null),
                new Attempt("GE210", "GENERAL_ELECTIVE", "2026-2027-1", "RETAKE", 95.0, null, 2, null));
        assertThat(creditsOf(passedCodesBy(twice, GENERAL_ELECTIVE, null), credits)).isEqualTo(2);
    }

    @Test @DisplayName("助手：明确提问走确定性核对，三个新工具均为只读 L0")
    void assistantRoutingAndToolLevels() {
        assertThat(AiChatService.phaseDTool("我总学分够了，为什么还显示有缺口")).isEqualTo("get_my_graduation_progress");
        assertThat(AiChatService.phaseDTool("我能不能毕业")).isEqualTo("get_my_graduation_progress");
        assertThat(AiChatService.phaseDTool("四门课挂科了都要重修吗")).isEqualTo("get_my_remedy_plan");
        assertThat(AiChatService.phaseDTool("我的通识选修还差多少学分")).isEqualTo("get_my_general_elective");
        assertThat(AiChatService.phaseDTool("我已经修了 8 分，为什么还要选通识课")).isEqualTo("get_my_general_elective");
        assertThat(AiChatService.phaseDTool("帮我把离散数学退掉")).isNull();
        assertThat(AiChatService.phaseDTool("午饭吃什么好呢")).isNull();
        AiToolService service = new AiToolService(mock(StudentMapper.class), mock(SelectionMapper.class), mock(SelectionService.class),
                mock(CourseService.class), mock(ApprovalRoutingService.class), mock(ApprovalService.class),
                mock(CourseRecommendationService.class), mock(NoticeMapper.class), mock(UserMapper.class), new CurrentSemester("2026-2027-1"));
        for (ToolDef tool : service.getTools()) {
            if (List.of("get_my_graduation_progress", "get_my_remedy_plan", "get_my_general_elective").contains(tool.getName()))
                assertThat(tool.getRevocability()).as(tool.getName()).isEqualTo(RevocabilityLevel.L0);
        }
        assertThat(service.getRevocabilityRegistry()).containsKeys("get_my_graduation_progress", "get_my_remedy_plan", "get_my_general_elective");
        // 未启用阶段 D 服务时返回错误卡，不抛出空指针
        assertThat(service.execute("get_my_remedy_plan", "{}", "ab01")).contains("未启用");
    }

    @Test
    void requiredNamesAreIndependentOfElectiveOrder() {
        assertThat(AiChatService.phaseDTool("通识课挂科了能补考吗")).isEqualTo("get_my_remedy_plan");
        var optional = Map.of("name", "艺术与审美", "required", false, "status", "MISSING");
        var missing = Map.of("name", "操作系统", "required", true, "status", "MISSING");
        var verify = Map.of("name", "毕业论文", "required", true, "status", "UNVERIFIED");
        for (var gaps : List.of(List.of(optional, missing, verify), List.of(verify, missing, optional))) {
            String summary = AiToolService.phaseDSummary("graduation_progress", Map.of(
                    "planStatus", "OK", "gaps", gaps, "summary", Map.of(
                            "earned", 25, "inProgress", 3, "pendingRecognition", 0, "remaining", 12)));
            assertThat(summary).contains("指定必修 2 门", "未修1门：操作系统", "待核实1门：毕业论文").doesNotContain("艺术与审美");
        }
    }

    @Test @DisplayName("摘要中的数字来自服务端结果，摘要不编造缺口")
    void summaryReflectsServerNumbers() {
        Map<String, Object> data = new HashMap<>();
        data.put("planStatus", "MISSING");
        assertThat(AiToolService.phaseDSummary("graduation_progress", data)).contains("不推断毕业资格");
        data.put("planStatus", "OK");
        data.put("summary", Map.of("earned", 15.0, "inProgress", 3.0, "pendingRecognition", 2.0, "remaining", 2.0));
        data.put("gaps", List.of(Map.of("name", "操作系统", "required", true)));
        String summary = AiToolService.phaseDSummary("graduation_progress", data);
        assertThat(summary).contains("已获 15 学分").contains("在修 3 学分").contains("操作系统").contains("指定必修 1 门");
    }

    @Test
    void mixedAcademicRequestsPreserveScope() {
        assertThat(AiChatService.phaseDTools("请分别调用工具查我个人的绩点和毕业要求中尚待完成的必修科目，两项都要。"))
                .containsExactly("get_my_graduation_progress", "get_my_gpa");
        assertThat(AiChatService.phaseDTools("不涉及补考，只看通识选修还缺多少分"))
                .containsExactly("get_my_general_elective");
        assertThat(AiChatService.phaseDTools("重修早已通过，毕业还差几分？"))
                .containsExactly("get_my_graduation_progress");
        assertThat(AiChatService.phaseDTools("能补考吗？通识还缺几分？毕业进度呢？"))
                .containsExactly("get_my_remedy_plan", "get_my_general_elective", "get_my_graduation_progress");
    }
}
