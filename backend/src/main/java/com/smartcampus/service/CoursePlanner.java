package com.smartcampus.service;

import com.smartcampus.entity.Course;
import com.smartcampus.entity.Selection;
import com.smartcampus.util.ScheduleUtils;
import java.util.*;

/** 对一个学期的课表快照做只读试算。同名教学班可替换，已有成绩的选课不可退。 */
public final class CoursePlanner {
    private CoursePlanner() {}

    public record Plan(Course target, Course remove, Course replacement, double creditsAfter,
                       boolean targetNeedsApproval, boolean replacementNeedsApproval) {}
    public record Result(double creditsBefore, List<Plan> plans, List<String> reasons) {}

    public static Result compare(List<Course> catalog, List<Selection> active, long targetId, String freeSlot) {
        Course requested = catalog.stream().filter(c -> c.getId() == targetId).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("请选择当前学期的教学班"));
        Map<Long, Selection> records = new HashMap<>();
        active.forEach(s -> records.put(s.getCourseId(), s));
        List<Course> held = catalog.stream().filter(c -> records.containsKey(c.getId())).toList();
        double before = held.stream().mapToDouble(CoursePlanner::credit).sum();
        List<Plan> plans = new ArrayList<>();
        Set<String> reasons = new LinkedHashSet<>();
        for (Course target : catalog) {
            if (!Objects.equals(requested.getName(), target.getName())) continue;
            if (records.containsKey(target.getId())) {
                reasons.add("教学班 #" + target.getId() + " 已在课表中");
                continue;
            }
            List<Course> blockers = held.stream().filter(c -> Objects.equals(c.getName(), target.getName())
                    || ScheduleUtils.conflicts(c.getScheduleTime(), target.getScheduleTime())
                    || !timeFits(c, freeSlot)).toList();
            String label = "教学班 #" + target.getId() + " · ";
            if (!timeFits(target, freeSlot)) {
                reasons.add(label + "排课时间待核实或占用预留时段");
                continue;
            }
            if (blockers.size() > 1) {
                reasons.add(label + "至少需要调整 " + blockers.size() + " 门已选课");
                continue;
            }
            double added = before + credit(target);
            if (blockers.isEmpty() && added <= SelectionService.MAX_CREDIT) {
                plans.add(plan(target, null, null, added));
                continue;
            }
            int previousSize = plans.size();
            for (Course old : blockers.isEmpty() ? held : blockers) {
                if (records.get(old.getId()).getScore() != null) {
                    reasons.add(label + old.getName() + "已出成绩，无法调换");
                    continue;
                }
                double afterDrop = added - credit(old);
                if (afterDrop > SelectionService.MAX_CREDIT) continue;
                plans.add(plan(target, old, null, afterDrop));
                if (Objects.equals(old.getName(), target.getName())) continue;
                for (Course alt : catalog) {
                    if (!Objects.equals(alt.getName(), old.getName()) || records.containsKey(alt.getId())
                            || !timeFits(alt, freeSlot) || afterDrop + credit(alt) > SelectionService.MAX_CREDIT
                            || ScheduleUtils.conflicts(alt.getScheduleTime(), target.getScheduleTime())) continue;
                    boolean conflict = held.stream().filter(c -> !c.getId().equals(old.getId()))
                            .anyMatch(c -> ScheduleUtils.conflicts(c.getScheduleTime(), alt.getScheduleTime()));
                    if (!conflict) plans.add(plan(target, old, alt, afterDrop + credit(alt)));
                }
            }
            if (plans.size() == previousSize && added > SelectionService.MAX_CREDIT)
                reasons.add(label + "在最多调整一门的范围内仍受学分上限限制");
        }
        plans.sort(Comparator.comparing((Plan p) -> p.remove() != null)
                .thenComparing(p -> p.remove() != null && p.replacement() == null
                        && !Objects.equals(p.remove().getName(), p.target().getName()))
                .thenComparing(p -> p.targetNeedsApproval() || p.replacementNeedsApproval())
                .thenComparing(p -> p.target().getId()));
        return new Result(before, plans, List.copyOf(reasons));
    }

    private static boolean timeFits(Course course, String freeSlot) {
        return ScheduleUtils.hasKnownSchedule(course.getScheduleTime())
                && !ScheduleUtils.conflicts(course.getScheduleTime(), freeSlot);
    }

    private static Plan plan(Course target, Course remove, Course replacement, double credits) {
        return new Plan(target, remove, replacement, credits, full(target), replacement != null && full(replacement));
    }

    private static double credit(Course course) {
        return course.getCredit() == null ? 0 : course.getCredit();
    }

    private static boolean full(Course course) {
        return (course.getCapacity() == null ? 0 : course.getCapacity())
                <= (course.getSelectedCount() == null ? 0 : course.getSelectedCount());
    }
}
