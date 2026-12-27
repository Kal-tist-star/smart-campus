package com.smartcampus.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 只接管可用本人选课明细直接回答的完整提问。其他问题继续原对话流程。 */
record AcademicQuery(String semester, boolean cumulative) {
    private static final Pattern TERM = Pattern.compile("本学期|这学期|这个学期|当前学期|\\d{4}-\\d{4}-[12]");
    private static final Pattern COUNTS = Pattern.compile(
            "(?:本人|我)?(?:的)?(?:已经|一共|总共|共)?(?:已选|选了|修了|选择了|选修了)(?:的课程|的课|课程|课)?(?:总共|一共|总计|有|是)?(?:几|多少)门(?:课|课程)?"
            + "|(?:本人|我)?(?:的)?(?:已选|选了|选修了|修了)(?:课程)?(?:学分(?:一共|总共|总数)?(?:是|有)?多少|(?:几|多少)(?:个)?学分)"
            + "|(?:本人|我)(?:的)?(?:目前|现在|当前)?(?:一共|总共)?(?:有|修了|选了)(?:多少学分|几门课|多少门课)"
            + "|(?:本人|我)(?:的)?(?:已选)?(?:课程数|学分)(?:有多少|是多少)"
            + "|(?:本人|我)?(?:的)?(?:已公布|已出|已经出|未出|还没出)(?:的)?(?:成绩|分)(?:的课程|的课|的已选课程)?(?:有|共|一共)?(?:几门|多少门|多少学分)(?:课)?");
    private static final Pattern GPA = Pattern.compile(
            "(?:为什么)?(?:本人|我)?(?:的)?(?:当前的|目前的)?(?:平均|加权平均)?(?:绩点|GPA)(?:是多少|多少|是几|是怎么(?:算|计算)(?:出来)?的|怎么(?:算|计算)(?:出来)?的|是\\d+(?:\\.\\d+)?)?"
            + "|(?:本人|我)?(?:的)?(?:用于|计入|参与)(?:平均)?绩点计算的(?:一共|总共)?(?:是|有)?多少学分"
            + "|为什么(?:本人|我)(?:的)?(?:已选|选了)\\d+(?:\\.\\d+)?学分[,，]?(?:但|却)?(?:算|计算)绩点时?(?:却)?只有\\d+(?:\\.\\d+)?(?:学分)?",
            Pattern.CASE_INSENSITIVE);

    static AcademicQuery parse(String message) {
        if (message == null) return null;
        String q = message.strip().replaceAll("\\s+|[？?。！!]+$", "")
                .replaceFirst("^(请问|请帮我查一下|帮我查一下|查一下|查询|我(?:现在|目前)?想(?:知道|了解|查一下))", "")
                .replaceFirst("^[，,：:]", "")
                .replaceFirst("[，,；;](?:有(?:什么|哪些)(?:提升|提高|学习)建议|(?:怎么|如何)(?:提升|提高)(?:绩点|GPA)?)$", "");
        Matcher term = TERM.matcher(q);
        String semester = null;
        if (term.find()) {
            semester = term.group();
            q = q.substring(0, term.start()) + q.substring(term.end()).replaceFirst("^的", "");
        }
        boolean gpa = GPA.matcher(q).matches();
        if (!gpa && !COUNTS.matcher(q).matches()) return null;
        if (gpa && semester == null && !message.contains("我") && !message.contains("本人")) return null;
        return new AcademicQuery(semester, gpa && semester == null && !q.contains("只有"));
    }

    String resolveSemester(String current) {
        if (cumulative) return null;
        return semester != null && Character.isDigit(semester.charAt(0)) ? semester : current;
    }
}
