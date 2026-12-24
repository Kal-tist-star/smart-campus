package com.smartcampus.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 上课时间冲突判断。
 *
 * 演示库的时间格式是“周一1-2节”“周三5-6节”，旧实现只做字符串相等比较，
 * 导致“周一1-2节”和“周一1-3节”不冲突。这里按“星期 + 节次区间”解析，
 * 同一星期且节次区间有交集才算冲突；无法解析的格式退回字符串相等判断。
 */
public final class ScheduleUtils {

    private static final Pattern SEGMENT = Pattern.compile(
            "周([一二三四五六日天])(?:第)?(\\d+)(?:\\s*-\\s*(\\d+))?节");
    private static final Pattern PERIOD = Pattern.compile("(?:第)?(\\d{1,2})(?:\\s*-\\s*(\\d{1,2}))?节");

    private ScheduleUtils() {
    }

    /** 同一次排课须满足星期和时段，不能将周三上午和周五下午拼成周三下午。 */
    public static boolean matchesPreference(String schedule, String day, String time) {
        if (schedule == null || schedule.isBlank()) return false;
        String weekday = day == null ? "" : day.strip().replace("星期", "周").replace("周天", "周日");
        String period = time == null ? "" : time.strip();
        int first = 1;
        int last = Integer.MAX_VALUE;
        switch (period) {
            case "" -> { }
            case "上午" -> last = 4;
            case "下午" -> { first = 5; last = 8; }
            case "晚上", "晚间" -> first = 9;
            default -> {
                Matcher match = PERIOD.matcher(period);
                if (!match.matches()) return false;
                first = Integer.parseInt(match.group(1));
                last = match.group(2) == null ? first : Integer.parseInt(match.group(2));
            }
        }
        for (int[] slot : parse(schedule)) {
            String slotDay = "周" + "一二三四五六日".charAt(slot[0] - 1);
            if ((weekday.isEmpty() || weekday.equals(slotDay)) && slot[1] >= first && slot[2] <= last) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasKnownSchedule(String schedule) {
        if (schedule == null || schedule.isBlank()) return false;
        String[] parts = schedule.strip().split("[,，、;/；\\s]+");
        for (String part : parts) {
            if (!SEGMENT.matcher(part).matches() || parse(part).isEmpty()) return false;
        }
        return parts.length > 0;
    }

    public static boolean conflicts(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        List<int[]> left = parse(a);
        List<int[]> right = parse(b);
        if (left.isEmpty() || right.isEmpty()) {
            return false;
        }
        for (int[] x : left) {
            for (int[] y : right) {
                if (x[0] == y[0] && x[1] <= y[2] && y[1] <= x[2]) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 返回 [星期(1-7), 起始节, 结束节] */
    private static List<int[]> parse(String schedule) {
        List<int[]> result = new ArrayList<>();
        Matcher m = SEGMENT.matcher(schedule);
        while (m.find()) {
            int day = dayOf(m.group(1));
            int start;
            int end;
            try {
                start = Integer.parseInt(m.group(2));
                end = m.group(3) == null ? start : Integer.parseInt(m.group(3));
            } catch (NumberFormatException e) {
                continue;
            }
            if (start > 0 && end >= start) {
                result.add(new int[]{day, start, end});
            }
        }
        return result;
    }

    private static int dayOf(String value) {
        return switch (value) {
            case "一" -> 1;
            case "二" -> 2;
            case "三" -> 3;
            case "四" -> 4;
            case "五" -> 5;
            case "六" -> 6;
            default -> 7; // 日/天
        };
    }
}
