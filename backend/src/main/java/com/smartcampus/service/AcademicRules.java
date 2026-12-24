package com.smartcampus.service;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 阶段 D 的纯计算规则：培养方案校验、学分分配、课程状态、补救门数与通识核算。
 * 不依赖数据库，便于用单测逐条核对制度口径。所有判断只接受已传入的事实，不推断缺失数据。
 */
public final class AcademicRules {
    private AcademicRules() {}

    public static final String PASSED = "PASSED", IN_PROGRESS = "IN_PROGRESS", PENDING_RECOGNITION = "PENDING_RECOGNITION",
            FAILED = "FAILED", MISSING = "MISSING", UNVERIFIED = "UNVERIFIED";
    /** 缺少权威结果时只能显示待核实的环节 */
    public static final Set<String> AUTHORITY_REQUIRED = Set.of("PRACTICE", "THESIS", "INTERNSHIP");
    public static final String GENERAL_ELECTIVE = "GENERAL_ELECTIVE";

    public record PlanCourse(String code, String name, String group, String category, double credits, String term, boolean required) {}
    public record Group(String code, String name, String category, double required) {}
    /** kind: NORMAL 普通 / RESIT 补考 / RETAKE 重修 / MAKEUP 补修 / EQUIVALENT 替代认定 */
    public record Attempt(String code, String category, String semester, String kind, Double score, Boolean passed,
                          long refId, String note, Long courseId) {
        public Attempt(String code, String category, String semester, String kind, Double score, Boolean passed,
                       long refId, String note) {
            this(code, category, semester, kind, score, passed, refId, note, null);
        }
        public boolean isPassed() { return passed != null ? passed : score != null && score >= 60; }
    }
    public record RemedyRule(String version, String audience, String scope, String graduateYear, Integer maxRetake,
                             Set<String> excluded, Set<String> exceptions, String excerpt, String source, String paragraph) {}

    // ---------- 培养方案 ----------

    /** 同一课程编号无论修读几次只计一次学分：存在通过的认定结果即视为获得。 */
    public static boolean coursePassed(List<Attempt> attempts, String code) {
        return attempts.stream().anyMatch(a -> Objects.equals(a.code(), code) && a.isPassed());
    }

    public static List<Attempt> attemptsOf(List<Attempt> attempts, String code) {
        return attempts.stream().filter(a -> Objects.equals(a.code(), code)).toList();
    }

    /** 课程组已获学分：只累计本组且已通过的课程，一个课程编号只属于一个课程组。 */
    public static double groupEarned(List<PlanCourse> plan, String group, List<Attempt> attempts) {
        return plan.stream().filter(c -> c.group().equals(group) && coursePassed(attempts, c.code()))
                .mapToDouble(PlanCourse::credits).sum();
    }

    public static double earned(List<PlanCourse> plan, List<Attempt> attempts) {
        return plan.stream().filter(c -> coursePassed(attempts, c.code())).mapToDouble(PlanCourse::credits).sum();
    }

    public static double inProgress(List<PlanCourse> plan, Set<String> inProgressCodes) {
        return plan.stream().filter(c -> inProgressCodes.contains(c.code())).mapToDouble(PlanCourse::credits).sum();
    }

    /** 方案内课程的状态。指定必修与组内选修使用同一判断；论文、实习缺权威结果时为待核实。 */
    public static String status(PlanCourse course, List<Attempt> attempts, Set<String> inProgressCodes,
                                Set<String> pendingCodes) {
        if (coursePassed(attempts, course.code())) return PASSED;
        if (pendingCodes.contains(course.code())) return PENDING_RECOGNITION;
        if (AUTHORITY_REQUIRED.contains(course.category())) return UNVERIFIED;
        if (inProgressCodes.contains(course.code())) return IN_PROGRESS;
        return attemptsOf(attempts, course.code()).isEmpty() ? MISSING : FAILED;
    }

    /** 方案发布前校验：课程组必须声明、同一学分不得重复分配、依赖不得成环、依赖须指向方案内课程。 */
    public static List<String> validatePlan(List<PlanCourse> plan, List<Group> groups, Map<String, List<String>> prereqs) {
        List<String> errors = new ArrayList<>();
        Set<String> groupCodes = groups.stream().map(Group::code).collect(Collectors.toSet());
        Map<String, String> allocation = new HashMap<>();
        for (PlanCourse c : plan) {
            if (!groupCodes.contains(c.group())) errors.add(c.code() + " 所属课程组 " + c.group() + " 未声明");
            String previous = allocation.put(c.code(), c.group());
            if (previous != null && !previous.equals(c.group()))
                errors.add(c.code() + " 同时分配到 " + previous + " 与 " + c.group() + "，同一学分不能重复分配");
            if (c.credits() <= 0) errors.add(c.code() + " 学分必须大于 0");
        }
        for (Map.Entry<String, List<String>> e : prereqs.entrySet()) {
            if (!allocation.containsKey(e.getKey())) errors.add("先修关系引用了方案外课程 " + e.getKey());
            for (String p : e.getValue()) if (!allocation.containsKey(p)) errors.add("先修关系引用了方案外课程 " + p);
        }
        List<String> cycle = cycle(prereqs);
        if (!cycle.isEmpty()) errors.add("课程依赖存在环：" + String.join(" → ", cycle));
        double groupSum = groups.stream().mapToDouble(Group::required).sum();
        double courseSum = plan.stream().mapToDouble(PlanCourse::credits).sum();
        if (groupSum > courseSum + 1e-9) errors.add("课程组要求合计 " + trim(groupSum) + " 学分超过方案课程合计 " + trim(courseSum) + " 学分");
        return errors;
    }

    /** 返回构成环的课程编号序列；无环返回空列表。 */
    public static List<String> cycle(Map<String, List<String>> prereqs) {
        Map<String, Integer> state = new HashMap<>();
        Deque<String> path = new ArrayDeque<>();
        for (String start : prereqs.keySet()) {
            List<String> found = dfs(start, prereqs, state, path);
            if (!found.isEmpty()) return found;
        }
        return List.of();
    }

    private static List<String> dfs(String node, Map<String, List<String>> prereqs, Map<String, Integer> state, Deque<String> path) {
        if (Integer.valueOf(1).equals(state.get(node))) {
            List<String> cycle = new ArrayList<>(path);
            cycle.add(node);
            int from = cycle.indexOf(node);
            return cycle.subList(from, cycle.size());
        }
        if (Integer.valueOf(2).equals(state.get(node))) return List.of();
        state.put(node, 1);
        path.addLast(node);
        for (String next : prereqs.getOrDefault(node, List.of())) {
            List<String> found = dfs(next, prereqs, state, path);
            if (!found.isEmpty()) return found;
        }
        path.pollLast();
        state.put(node, 2);
        return List.of();
    }

    /** 有效期重叠：同一适用范围的两个版本日期区间相交即冲突（含首尾同日）。 */
    public static boolean overlaps(LocalDate aFrom, LocalDate aTo, LocalDate bFrom, LocalDate bTo) {
        return !aTo.isBefore(bFrom) && !bTo.isBefore(aFrom);
    }

    /** 某门课的直接先修与直接后继。只展示方案正式声明的关系。 */
    public static Map<String, List<String>> neighbours(String code, Map<String, List<String>> prereqs) {
        List<String> before = new ArrayList<>(prereqs.getOrDefault(code, List.of()));
        List<String> after = prereqs.entrySet().stream().filter(e -> e.getValue().contains(code))
                .map(Map.Entry::getKey).sorted().toList();
        return Map.of("prerequisites", before, "successors", after);
    }

    // ---------- 挂科补救 ----------

    /** 按毕业届匹配唯一适用制度。指定届规则优先于其他在校生规则；两者都不命中或同时命中返回 null。 */
    public static RemedyRule match(List<RemedyRule> rules, String graduateYear) {
        if (graduateYear == null) return null;
        List<RemedyRule> hits = rules.stream().filter(r -> switch (r.scope()) {
            case "GRADUATE_YEAR" -> graduateYear.equals(r.graduateYear());
            case "OTHERS" -> !graduateYear.equals(r.graduateYear());
            default -> false;
        }).toList();
        return hits.size() == 1 ? hits.get(0) : null;
    }

    /** 该类别是否组织重修：例外类别允许；排除类别不组织；其余按常规组织。 */
    public static boolean retakeOrganized(String category, RemedyRule rule) {
        if (rule == null || category == null) return false;
        if (rule.exceptions().contains(category)) return true;
        return !rule.excluded().contains(category);
    }

    /**
     * 把未通过课程分成本学期可重修与超出上限两部分。超出上限的课程保留在列表中并说明原因。
     * maxRetake 为空表示该届不受门数限制。
     */
    public static List<String> overQuota(List<String> retakeCandidates, Integer maxRetake) {
        if (maxRetake == null || retakeCandidates.size() <= maxRetake) return List.of();
        return retakeCandidates.subList(maxRetake, retakeCandidates.size());
    }

    /** 重修课程无补考：最近一次修读为重修且未通过时，补考不是可选路径。 */
    public static boolean retakeFailed(List<Attempt> attempts, String code) {
        List<Attempt> own = attemptsOf(attempts, code);
        if (own.isEmpty()) return false;
        Attempt last = own.get(own.size() - 1);
        return "RETAKE".equals(last.kind()) && !last.isPassed();
    }

    // ---------- 通识选修 ----------

    /** 截止学期（含）之前通过的某类课程编号集合；之后获得的只更新当前进度。 */
    public static Set<String> passedCodesBy(List<Attempt> attempts, String category, String cutoffSemester) {
        Set<String> passed = new LinkedHashSet<>();
        for (Attempt a : attempts) {
            if (category.equals(a.category()) && a.isPassed()
                    && (cutoffSemester == null || a.semester().compareTo(cutoffSemester) <= 0)) passed.add(a.code());
        }
        return passed;
    }

    /** 某类课程编号的去重学分合计，须由调用方传入课程编号对应的学分。 */
    public static double creditsOf(Collection<String> codes, Map<String, Double> creditByCode) {
        return codes.stream().mapToDouble(c -> creditByCode.getOrDefault(c, 0.0)).sum();
    }

    public static String trim(double d) {
        return java.math.BigDecimal.valueOf(d).setScale(2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }
}
