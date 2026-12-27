package com.smartcampus.service;

import com.smartcampus.common.ForbiddenException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

import static com.smartcampus.service.AcademicRules.*;

/** F05 毕业进度与课程依赖地图。只读取正式发布的培养方案与已登记的考核记录，不推断毕业资格。 */
@Service
@RequiredArgsConstructor
public class AcademicProgressService {
    private final JdbcTemplate db;
    private final AcademicRegistry registry;

    public record Plan(long id, String code, int version, String title, long majorId, String level, String enrollYear,
                       double total, boolean sample, String sourceNote, String status, String reviewer,
                       LocalDate from, LocalDate to) {}

    List<Plan> plans(AcademicRegistry.Student s, String status) {
        if (s.majorId() == null || s.level() == null || s.enrollYear() == null) return List.of();
        return db.query("""
                select * from training_plan where major_id=? and education_level=? and enroll_year=?
                """ + ("PUBLISHED".equals(status) ? " and status='PUBLISHED'" : "")
                + " order by version desc", (rs, i) -> new Plan(rs.getLong("id"), rs.getString("code"), rs.getInt("version"),
                rs.getString("title"), rs.getLong("major_id"), rs.getString("education_level"), rs.getString("enroll_year"),
                rs.getDouble("total_credits"), rs.getBoolean("is_sample"), rs.getString("source_note"), rs.getString("status"),
                rs.getString("reviewer"), rs.getObject("valid_from", LocalDate.class), rs.getObject("valid_to", LocalDate.class)),
                s.majorId(), s.level(), s.enrollYear());
    }

    public Map<String, Object> progress(String username) {
        var student = registry.student(username);
        List<Attempt> attempts = registry.attempts(student.id());
        Set<String> inProgress = registry.inProgressCodes(student.id());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("student", student);
        out.put("computedAt", LocalDateTime.now(AcademicRegistry.SCHOOL));
        List<Plan> candidates = plans(student, "PUBLISHED").stream()
                .filter(p -> AcademicRules.overlaps(p.from(), p.to(), LocalDate.now(AcademicRegistry.SCHOOL), LocalDate.now(AcademicRegistry.SCHOOL)))
                .toList();
        if (student.majorId() == null || student.level() == null || student.enrollYear() == null) {
            out.put("planStatus", "UNVERIFIED");
            out.put("issues", List.of("学籍层次、入学年级或专业未登记，无法匹配培养方案。请联系教务处核对学籍后再查看毕业进度。"));
            out.put("facts", facts(attempts, inProgress));
            return out;
        }
        if (candidates.size() != 1) {
            out.put("planStatus", candidates.isEmpty() ? "MISSING" : "AMBIGUOUS");
            out.put("issues", List.of(candidates.isEmpty()
                    ? "未登记适用的正式培养方案。以下仅展示已有修读事实，系统不推断毕业资格。"
                    : "适用的培养方案版本不唯一，请联系教务处确认后查看。"));
            out.put("facts", facts(attempts, inProgress));
            return out;
        }
        Plan plan = candidates.get(0);
        List<Group> groups = db.query("select * from plan_group where plan_id=? order by group_code", (rs, i) ->
                new Group(rs.getString("group_code"), rs.getString("group_name"), rs.getString("category"),
                        rs.getDouble("required_credits")), plan.id());
        List<PlanCourse> courses = db.query("""
                select p.*,g.category gcat from plan_course p join plan_group g on g.plan_id=p.plan_id and g.group_code=p.group_code
                where p.plan_id=? order by p.recommended_term,p.id
                """, (rs, i) -> new PlanCourse(rs.getString("course_code"), rs.getString("course_name"), rs.getString("group_code"),
                rs.getString("gcat"),
                rs.getDouble("credits"), rs.getString("recommended_term"), rs.getBoolean("is_required")), plan.id());
        Map<String, List<String>> prereqs = new LinkedHashMap<>();
        for (var row : db.queryForList("select course_code,prereq_code from course_prereq where plan_id=? order by course_code,prereq_code", plan.id()))
            prereqs.computeIfAbsent((String) row.get("course_code"), k -> new ArrayList<>()).add((String) row.get("prereq_code"));

        // 转专业替代：已认定的计为通过，待认定的单列。
        List<Map<String, Object>> equivalences = db.queryForList("""
                select e.*,c.course_code original_code,c.name original_name from course_equivalence e join course c on c.id=e.original_course_id
                where e.student_id=? and e.plan_id=? order by (e.status='APPROVED') desc, e.target_course_code, e.original_course_id, e.id
                """, student.id(), plan.id());
        Set<String> pending = new LinkedHashSet<>();
        Set<String> planCodes = new HashSet<>();
        courses.forEach(c -> planCodes.add(c.code()));
        // 只接受独立来源。方案内达标已计分，未达标也不能用替代结果继续转出。
        List<Attempt> original = List.copyOf(attempts);
        Set<String> consumed = new HashSet<>();
        List<String> issues = new ArrayList<>();
        for (var e : equivalences) {
            if (!Set.of("APPROVED", "PENDING").contains(e.get("status"))) continue;
            long id = ((Number) e.get("original_course_id")).longValue();
            String source = AcademicRegistry.code((String) e.get("original_code"), id);
            String target = (String) e.get("target_course_code");
            // 转专业旧课可能只有有效选课与认定单。已有不通过记录时不能用选课覆盖。
            boolean enrolledOnly = inProgress.contains(source) && original.stream()
                    .noneMatch(a -> a.code().equals(source) || Objects.equals(a.courseId(), id));
            if (!planCodes.contains(target) || planCodes.contains(source)
                    || (!coursePassed(original, source) && !enrolledOnly)
                    || coursePassed(original, target) || !consumed.add(source)) {
                issues.add("替代课程 " + target + " 的来源已占用、缺乏独立依据或目标冲突，暂不计分，请联系教务处核实。");
                continue;
            }
            if ("PENDING".equals(e.get("status"))) pending.add((String) e.get("target_course_code"));
            else if ("APPROVED".equals(e.get("status"))) attempts.add(new Attempt((String) e.get("target_course_code"),
                    null, null, "EQUIVALENT", null, true, ((Number) e.get("id")).longValue(),
                    "替代认定：" + e.get("original_name") + " → " + e.get("target_course_code") + " · " + e.get("basis")));
        }

        List<Map<String, Object>> nodes = new ArrayList<>();
        double earned = 0, inProgressCredits = 0, pendingCredits = 0;
        List<Map<String, Object>> gaps = new ArrayList<>();
        for (PlanCourse c : courses) {
            String status = AcademicRules.status(c, attempts, inProgress, pending);
            var n = new LinkedHashMap<String, Object>();
            n.put("code", c.code());
            n.put("name", c.name());
            n.put("group", c.group());
            n.put("category", c.category());
            n.put("credits", c.credits());
            n.put("term", c.term());
            n.put("required", c.required());
            n.put("status", status);
            n.put("attempts", attemptsOf(attempts, c.code()).size());
            n.putAll(AcademicRules.neighbours(c.code(), prereqs));
            nodes.add(n);
            if (PASSED.equals(status)) earned += c.credits();
            else if (IN_PROGRESS.equals(status)) inProgressCredits += c.credits();
            else if (PENDING_RECOGNITION.equals(status)) pendingCredits += c.credits();
            if (!PASSED.equals(status) && !IN_PROGRESS.equals(status)) {
                var gap = new LinkedHashMap<String, Object>();
                gap.put("code", c.code());
                gap.put("name", c.name());
                gap.put("credits", c.credits());
                gap.put("required", c.required());
                gap.put("status", status);
                gap.put("group", c.group());
                gap.put("category", c.category());
                gaps.add(gap);
            }
        }
        List<Map<String, Object>> groupRows = new ArrayList<>();
        for (Group g : groups) {
            double got = AcademicRules.groupEarned(courses, g.code(), attempts);
            double doing = courses.stream().filter(c -> c.group().equals(g.code()) && IN_PROGRESS.equals(
                    AcademicRules.status(c, attempts, inProgress, pending))).mapToDouble(PlanCourse::credits).sum();
            var row = new LinkedHashMap<String, Object>();
            row.put("code", g.code());
            row.put("name", g.name());
            row.put("category", g.category());
            row.put("required", g.required());
            row.put("earned", got);
            row.put("inProgress", doing);
            row.put("remaining", Math.max(0, g.required() - got - doing));
            row.put("met", got >= g.required() - 1e-9);
            groupRows.add(row);
        }
        // 方案外已获学分单列，不参与任何课程组分配。
        Set<String> extra = new LinkedHashSet<>();
        attempts.stream().filter(Attempt::isPassed).map(Attempt::code).filter(c -> !planCodes.contains(c)).forEach(extra::add);
        double extraCredits = AcademicRules.creditsOf(extra, registry.creditByCode(extra));
        double remaining = Math.max(0, plan.total() - earned - inProgressCredits - pendingCredits);

        out.put("planStatus", "OK");
        Map<String, Object> planView = new LinkedHashMap<>();
        planView.put("id", plan.id());
        planView.put("code", plan.code());
        planView.put("version", plan.version());
        planView.put("title", plan.title());
        planView.put("level", plan.level());
        planView.put("enrollYear", plan.enrollYear());
        planView.put("total", plan.total());
        planView.put("isSample", plan.sample());
        planView.put("sourceNote", plan.sourceNote());
        out.put("plan", planView);
        out.put("summary", Map.of("earned", earned, "inProgress", inProgressCredits, "pendingRecognition", pendingCredits,
                "remaining", remaining, "extraCredits", extraCredits, "total", plan.total()));
        out.put("groups", groupRows);
        out.put("gaps", gaps);
        out.put("nodes", nodes);
        out.put("equivalences", equivalences);
        out.put("issues", issues);
        out.put("notice", "进度按已登记的培养方案与考核记录计算，毕业资格由授权人员认定。"
                + (plan.sample() ? " 当前方案为显著标注的虚构样本。" : ""));
        return out;
    }

    private List<Map<String, Object>> facts(List<Attempt> attempts, Set<String> inProgress) {
        List<Map<String, Object>> rows = new ArrayList<>();
        var names = registry.courses(attempts.stream().map(Attempt::courseId).filter(Objects::nonNull).distinct().toList());
        for (Attempt a : attempts) {
            var row = new LinkedHashMap<String, Object>();
            row.put("code", a.code());
            var course = a.courseId() == null ? null : names.get(a.courseId());
            row.put("name", course == null ? null : course.name());
            row.put("category", a.category());
            row.put("semester", a.semester());
            row.put("kind", a.kind());
            row.put("score", a.score());
            row.put("passed", a.isPassed());
            rows.add(row);
        }
        return rows;
    }

    /** 点击缺口追溯：方案课程、原始教学班、全部修读记录与认定依据。 */
    public Map<String, Object> trace(String username, String code) {
        var student = registry.student(username);
        List<Map<String, Object>> selections = db.queryForList("""
                select s.id,s.course_id,c.name,c.course_code,c.semester,c.credit,s.score,s.score_type,s.status,s.select_time,s.update_time
                from selection s join course c on c.id=s.course_id where s.student_id=? and coalesce(c.course_code,concat('COURSE#',c.id))=? order by s.id
                """, student.id(), code);
        List<Map<String, Object>> records = db.queryForList("""
                select a.*,c.name from assessment_record a join course c on c.id=a.course_id
                where a.student_id=? and coalesce(a.course_code,c.course_code,concat('COURSE#',c.id))=? order by a.id
                """, student.id(), code);
        List<Map<String, Object>> equivalences = db.queryForList("""
                select e.*,c.name original_name from course_equivalence e join course c on c.id=e.original_course_id
                where e.student_id=? and e.target_course_code=? order by e.id
                """, student.id(), code);
        List<Map<String, Object>> offerings = db.queryForList("""
                select c.id,c.name,c.semester,c.schedule_time,c.capacity,c.selected_count,c.course_code
                from course c where coalesce(c.course_code,concat('COURSE#',c.id))=? order by c.semester desc,c.id
                """, code);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("attempts", registry.attempts(student.id()).stream().filter(a -> a.code().equals(code)).toList());
        out.put("selections", selections);
        out.put("records", records);
        out.put("equivalences", equivalences);
        out.put("offerings", offerings);
        out.put("inProgress", registry.inProgressCodes(student.id()).contains(code));
        out.put("basis", "同一课程编号多次修读（含补考、重修、补修）只计一次学分，取通过的认定结果；" +
                "转专业课程须完成替代认定后才计入方案。依据：培养方案版本与教务认定记录。");
        out.put("dataUpdatedAt", LocalDateTime.now(AcademicRegistry.SCHOOL));
        return out;
    }

    /** 只读校验，不改变方案状态。 */
    public Map<String, Object> check(long planId) {
        Plan plan = plan(planId);
        return checkResult(plan, planId);
    }

    private Map<String, Object> checkResult(Plan plan, long planId) {
        List<Group> groups = db.query("select * from plan_group where plan_id=?", (rs, i) -> new Group(rs.getString("group_code"),
                rs.getString("group_name"), rs.getString("category"), rs.getDouble("required_credits")), planId);
        List<PlanCourse> courses = db.query("select * from plan_course where plan_id=?", (rs, i) -> new PlanCourse(
                rs.getString("course_code"), rs.getString("course_name"), rs.getString("group_code"), null,
                rs.getDouble("credits"), rs.getString("recommended_term"), rs.getBoolean("is_required")), planId);
        Map<String, List<String>> prereqs = new LinkedHashMap<>();
        for (var row : db.queryForList("select course_code,prereq_code from course_prereq where plan_id=?", planId))
            prereqs.computeIfAbsent((String) row.get("course_code"), k -> new ArrayList<>()).add((String) row.get("prereq_code"));
        List<String> errors = new ArrayList<>(AcademicRules.validatePlan(courses, groups, prereqs));
        for (Plan other : db.query("select * from training_plan where status='PUBLISHED' and id<>?", (rs, i) -> new Plan(
                rs.getLong("id"), rs.getString("code"), rs.getInt("version"), rs.getString("title"), rs.getLong("major_id"),
                rs.getString("education_level"), rs.getString("enroll_year"), rs.getDouble("total_credits"),
                rs.getBoolean("is_sample"), rs.getString("source_note"), rs.getString("status"), rs.getString("reviewer"),
                rs.getObject("valid_from", LocalDate.class), rs.getObject("valid_to", LocalDate.class)), planId)) {
            if (other.majorId() == plan.majorId() && Objects.equals(other.level(), plan.level())
                    && Objects.equals(other.enrollYear(), plan.enrollYear())
                    && AcademicRules.overlaps(plan.from(), plan.to(), other.from(), other.to()))
                errors.add("与已发布版本 " + other.code() + " V" + other.version() + " 的有效期重叠（" + other.from() + " 至 " + other.to() + "）");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("planId", planId);
        out.put("errors", errors);
        out.put("canPublish", errors.isEmpty());
        return out;
    }

    /** 正式发布由授权人员在管理端执行；存在环、重叠或重复分配时拒绝。 */
    @Transactional
    public Map<String, Object> publish(long planId, String reviewer) {
        db.queryForList("select id from training_plan where id=? for update", planId);
        Plan plan = plan(planId);
        if (!"DRAFT".equals(plan.status())) throw new IllegalArgumentException("仅草稿状态的方案可以发布");
        Map<String, Object> result = checkResult(plan, planId);
        if (Boolean.TRUE.equals(result.get("canPublish"))) {
            db.update("update training_plan set status='PUBLISHED',reviewer=?,published_at=? where id=? and status='DRAFT'",
                    reviewer, LocalDateTime.now(AcademicRegistry.SCHOOL), planId);
            result.put("published", true);
        } else result.put("published", false);
        return result;
    }

    private Plan plan(long id) {
        List<Plan> rows = db.query("select * from training_plan where id=?", (rs, i) -> new Plan(rs.getLong("id"),
                rs.getString("code"), rs.getInt("version"), rs.getString("title"), rs.getLong("major_id"),
                rs.getString("education_level"), rs.getString("enroll_year"), rs.getDouble("total_credits"),
                rs.getBoolean("is_sample"), rs.getString("source_note"), rs.getString("status"), rs.getString("reviewer"),
                rs.getObject("valid_from", LocalDate.class), rs.getObject("valid_to", LocalDate.class)), id);
        if (rows.isEmpty()) throw new ForbiddenException("培养方案不存在");
        return rows.get(0);
    }

    public List<Map<String, Object>> listPlans() {
        return db.queryForList("""
                select p.id,p.code,p.version,p.title,p.education_level,p.enroll_year,p.total_credits,p.status,p.is_sample,
                       p.valid_from,p.valid_to,m.name major_name,
                       (select count(*) from plan_course x where x.plan_id=p.id) courses
                from training_plan p join major m on m.id=p.major_id order by p.major_id,p.enroll_year,p.version
                """);
    }
}
