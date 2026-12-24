package com.smartcampus.service;

import com.smartcampus.config.CurrentSemester;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

import static com.smartcampus.service.AcademicRules.*;

/** F06 智能挂科诊断。只读取考核记录、正式补考名单与适用制度，再由程序给出逐门建议。 */
@Service
@RequiredArgsConstructor
public class RemedyService {
    private final JdbcTemplate db;
    private final AcademicRegistry registry;
    private final AcademicProgressService progress;
    private final CurrentSemester term;

    private List<RemedyRule> rules() {
        return db.query("""
                select * from remedy_rule where semester=? and published=1 and ? between valid_from and valid_to
                """, (rs, i) -> new RemedyRule(rs.getString("version"), rs.getString("audience"), rs.getString("scope"),
                rs.getString("graduate_year"), rs.getObject("max_retake", Integer.class),
                split(rs.getString("excluded_categories")), split(rs.getString("exception_categories")),
                rs.getString("excerpt"), rs.getString("source_url"), rs.getString("paragraph")),
                term.value(), LocalDate.now(AcademicRegistry.SCHOOL));
    }

    static Set<String> split(String value) {
        Set<String> out = new LinkedHashSet<>();
        if (value != null) for (String v : value.split(",")) if (!v.isBlank()) out.add(v.trim());
        return out;
    }

    private record Roster(String state, String batch) {}

    /** 正式补考名单：有本人记录为具备资格；名单已发布但无本人记录为不在名单；无名单则待核实。 */
    private Roster roster(long studentId, Attempt latest, List<Attempt> attempts) {
        if (latest == null || latest.courseId() == null) return new Roster("NOT_PUBLISHED", null);
        var batches = db.queryForList("""
                select batch,max(student_id=?) mine from resit_roster
                where semester=? and published=1 and published_at<=now() and course_id=?
                group by batch
                """, studentId, term.value(), latest.courseId());
        if (batches.isEmpty()) return new Roster("NOT_PUBLISHED", null);
        // 名单仅标教学班；同班多次考核或同一期多个教学班时不能推断具体资格。
        if (batches.size() > 1 || latest.semester() == null || attempts.stream().anyMatch(a -> a != latest
                && (a.semester() == null || latest.semester().equals(a.semester())
                || latest.courseId().equals(a.courseId())))) return new Roster("AMBIGUOUS", null);
        var batch = batches.get(0);
        return ((Number) batch.get("mine")).intValue() == 1
                ? new Roster("ELIGIBLE", (String) batch.get("batch")) : new Roster("NOT_LISTED", null);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> plan(String username) {
        var student = registry.student(username);
        List<Attempt> attempts = registry.attempts(student.id());
        Set<String> inProgress = registry.inProgressCodes(student.id());
        Map<String, List<Long>> courseIds = registry.courseIdsByCode(student.id());
        Map<Long, AcademicRegistry.CourseInfo> info = registry.courses(courseIds.values().stream().flatMap(List::stream).toList());
        Map<String, String> names = new HashMap<>(), categories = new HashMap<>();
        Map<String, Double> credits = new HashMap<>();
        info.values().forEach(c -> { names.put(c.code(), c.name()); categories.put(c.code(), c.category()); credits.put(c.code(), c.credit()); });

        // 方案要求但从未修读的课程按补修处理；没有正式方案时不推断。
        Map<String, Object> progressView = progress.progress(username);
        Set<String> requiredMissing = new LinkedHashSet<>();
        if ("OK".equals(progressView.get("planStatus"))) {
            for (var gap : (List<Map<String, Object>>) progressView.get("gaps"))
                if (Boolean.TRUE.equals(gap.get("required")) && Set.of(MISSING, UNVERIFIED).contains(String.valueOf(gap.get("status")))) {
                    requiredMissing.add(String.valueOf(gap.get("code")));
                    names.putIfAbsent(String.valueOf(gap.get("code")), String.valueOf(gap.get("name")));
                    categories.putIfAbsent(String.valueOf(gap.get("code")), (String) gap.get("category"));
                }
        }

        List<RemedyRule> published = rules();
        RemedyRule rule = AcademicRules.match(published, student.graduateYear());
        List<String> issues = new ArrayList<>();
        if (rule == null) issues.add(student.graduateYear() == null
                ? "学籍未登记预计毕业届，无法匹配重修制度，请先到教务处核对学籍"
                : "未能匹配到适用于 " + student.graduateYear() + " 届的本学期重修制度，门数限制待教务处核实");

        // 待处理课程：有修读记录且未通过，或方案必修但漏修。
        LinkedHashSet<String> pending = new LinkedHashSet<>();
        for (Attempt a : attempts) if (!coursePassed(attempts, a.code())) pending.add(a.code());
        pending.addAll(requiredMissing);
        List<Map<String, Object>> items = new ArrayList<>();
        List<String> retakeCandidates = new ArrayList<>();
        int makeupCount = 0;
        for (String code : pending) {
            String category = categories.get(code);
            List<Attempt> own = attemptsOf(attempts, code).stream()
                    .sorted(Comparator.comparing(Attempt::semester, Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();
            Attempt latest = own.isEmpty() ? null : own.get(own.size() - 1);
            if (latest != null) category = latest.category();
            boolean organized = AcademicRules.retakeOrganized(category, rule);
            boolean doing = inProgress.contains(code);
            var item = new LinkedHashMap<String, Object>();
            item.put("code", code);
            item.put("name", names.getOrDefault(code, code));
            item.put("category", category);
            item.put("categoryLabel", label(category));
            item.put("credits", credits.get(code));
            item.put("attempts", own.size());
            item.put("inProgress", doing);
            item.put("lastKind", own.isEmpty() ? null : own.get(own.size() - 1).kind());
            item.put("scores", own.stream().map(Attempt::score).toList());
            Roster roster = doing ? new Roster("IN_PROGRESS", null) : roster(student.id(), latest, own);
            if (latest != null) {
                item.put("assessmentSemester", latest.semester());
                item.put("assessmentCourseId", latest.courseId());
                item.put("assessmentRef", latest.refId());
            }
            item.put("resit", roster.state());
            item.put("resitBatch", roster.batch());
            String advice, basis, tone, route;
            if (rule == null || category == null) {
                advice = "适用制度或课程类别待核实，请联系教务处";
                basis = "缺少唯一适用制度或课程类别";
                tone = "info"; route = "MANUAL";
            } else if (AUTHORITY_REQUIRED.contains(category)) {
                advice = own.isEmpty() ? "尚未登记论文或实习结果，请向学院核实后由授权人员登记" : "实践环节缺少权威结果，请向学院核实";
                basis = "论文、实习等结果由授权人员认定";
                tone = "info"; route = "MANUAL";
            } else if (own.isEmpty()) {
                makeupCount++;
                advice = "漏修课程，按补修办理；补修门数与重修门数分别计算";
                basis = "方案要求该课程但未查到修读记录";
                tone = "warning"; route = "MAKEUP";
            } else if (!organized) {
                advice = "该类课程不组织重修和补修，请改选同组其他课程";
                basis = rule.audience() + "：" + rule.excerpt();
                tone = "warning"; route = "RESELECT";
            } else if (AcademicRules.retakeFailed(own, code)) {
                advice = "重修课程无补考，须再次重修";
                basis = rule.audience() + "：" + rule.excerpt();
                tone = "danger"; route = "RETAKE";
                retakeCandidates.add(code);
            } else if (roster.state().equals("AMBIGUOUS")) {
                advice = "补考名单无法唯一对应本次考核，请向教务处核实适用批次";
                basis = "未能唯一匹配考核批次";
                tone = "info"; route = "VERIFY";
            } else if (roster.state().equals("ELIGIBLE")) {
                advice = "已列入正式补考名单，可参加 " + roster.batch() + " 补考";
                basis = "正式补考资格名单（" + roster.batch() + "）";
                tone = "success"; route = "RESIT";
            } else if (roster.state().equals("NOT_LISTED")) {
                advice = "不在本批次正式补考名单内，按重修办理";
                basis = "正式补考名单已发布且无本人记录";
                tone = "warning"; route = "RETAKE";
                retakeCandidates.add(code);
            } else if (roster.state().equals("NOT_PUBLISHED") || doing) {
                advice = doing ? "正在重修，等待成绩；重修课程无补考" : "补考资格待核实：正式名单尚未发布，不能仅凭成绩判断";
                basis = "缺少正式补考资格名单时不推断资格";
                tone = "info"; route = doing ? "WAIT" : "VERIFY";
            } else {
                advice = "按重修办理";
                basis = rule.audience();
                tone = "warning"; route = "RETAKE";
                retakeCandidates.add(code);
            }
            item.put("advice", advice);
            item.put("basis", basis);
            item.put("tone", tone);
            item.put("route", route);
            items.add(item);
        }
        List<String> over = AcademicRules.overQuota(retakeCandidates, rule == null ? null : rule.maxRetake());
        int allowed = retakeCandidates.size() - over.size();
        for (var item : items) {
            if (over.contains(item.get("code"))) {
                item.put("advice", "超出本学期重修门数上限（" + rule.maxRetake() + " 门），本学期不能登记，请下学期重修或先处理其他课程");
                item.put("tone", "danger");
                item.put("overQuota", true);
            }
        }
        List<String> anomalies = new ArrayList<>();
        for (String code : pending) {
            List<Attempt> own = attemptsOf(attempts, code);
            long normal = own.stream().filter(a -> "NORMAL".equals(a.kind())).count();
            if (normal > 1) anomalies.add(names.get(code) + " 存在 " + normal + " 次普通修读记录，请核对是否重复录入");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("student", student);
        out.put("computedAt", LocalDateTime.now(AcademicRegistry.SCHOOL));
        out.put("rule", rule == null ? null : Map.of("version", rule.version(), "audience", rule.audience(), "maxRetake",
                rule.maxRetake() == null ? "不受限" : rule.maxRetake(), "excluded", rule.excluded(), "exceptions", rule.exceptions(),
                "source", rule.source(), "paragraph", rule.paragraph(), "excerpt", rule.excerpt()));
        out.put("items", items);
        out.put("retakeCount", allowed);
        out.put("overQuota", over);
        out.put("makeupCount", makeupCount);
        out.put("issues", issues);
        out.put("anomalies", anomalies);
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("label", "查看重修、补修与补考安排");
        entry.put("path", "/academic");
        entry.put("tab", "remedy");
        out.put("entry", entry);
        out.put("deadline", deadline());
        out.put("manual", "以上建议依据已登记的考核记录与制度版本。名单、门数或课程类别有疑问时，请携带学生证到教务处学籍窗口核实。");
        return out;
    }

    /** 办理期限：当前已发布窗口的截止时刻；没有窗口时为空，页面提示待公布。 */
    private Object deadline() {
        List<LocalDateTime> rows = db.queryForList("select closes_at from selection_window where semester=? and kind='REMEDY' and published=1 and closes_at>=? order by closes_at",
                LocalDateTime.class, term.value(), LocalDateTime.now(AcademicRegistry.SCHOOL));
        return rows.size() == 1 ? rows.get(0) : null;
    }

    static String label(String category) {
        if (category == null) return "类别待核实";
        return switch (category) {
            case "REQUIRED_MAJOR" -> "专业必修";
            case "ELECTIVE_MAJOR" -> "专业任选";
            case "REQUIRED_GENERAL" -> "公共必修";
            case "GENERAL_ELECTIVE" -> "通识选修";
            case "PUBLIC_ART" -> "公共艺术";
            case "PRACTICE" -> "实践环节";
            case "THESIS" -> "毕业论文";
            case "INTERNSHIP" -> "实习";
            default -> category;
        };
    }
}
