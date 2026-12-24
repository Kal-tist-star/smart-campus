package com.smartcampus.ai;

/**
 * 工具可撤销性分级（AI 写操作治理）。
 *
 * <p>分级依据「操作执行后的可回退程度」，而不是「操作是否写库」：
 * <ul>
 *   <li>L0 只读：无副作用，重复执行结果一致；</li>
 *   <li>L1 可撤销写：退课 / 补选 / 选课。执行后可再次申请回补或调整，且本身仍走审批链；</li>
 *   <li>L2 需流程确认的写：请假 / 调课。会联动考勤、课表等衍生状态，必须走审批流程；</li>
 *   <li>L3 不可撤销 / 高风险：改成绩、发正式通知。一经执行无法回退，
 *       <b>AI 不得直接执行</b>，只能返回「需人工审核」并把操作转交人工。</li>
 * </ul>
 *
 * <p>约定：{@link #requiresSnapshot()} 为 true 的级别，执行前后必须落
 * {@code ai_chat_log.before_snapshot / after_snapshot} 审计快照。
 */
public enum RevocabilityLevel {

    /** 只读查询：查成绩 / GPA / 课表 / 课程信息 / 公告 */
    L0("L0", "只读查询", "无副作用，可随时重复执行", true, false),

    /** 可撤销写：退课 / 补选 / 选课 */
    L1("L1", "可撤销写操作", "退课、补选、选课：结果可回补或再次调整，仍走审批链", true, true),

    /** 需流程确认的写：请假 / 调课 */
    L2("L2", "需流程确认的写操作", "请假、调课：联动考勤与课表，必须先经审批流程", true, true),

    /** 不可撤销 / 高风险：改成绩 / 发正式通知 */
    L3("L3", "不可撤销的高风险操作", "改成绩、发正式通知：AI 不可直接执行，必须转人工审核", false, true);

    private final String code;
    private final String label;
    private final String description;

    /** 是否允许 AI 在 Function Calling 链路里直接执行（L3 = false） */
    private final boolean aiExecutable;

    /** 执行前后是否需要写审计快照（L1 / L2 / L3 需要） */
    private final boolean requiresSnapshot;

    RevocabilityLevel(String code, String label, String description,
                      boolean aiExecutable, boolean requiresSnapshot) {
        this.code = code;
        this.label = label;
        this.description = description;
        this.aiExecutable = aiExecutable;
        this.requiresSnapshot = requiresSnapshot;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    public boolean aiExecutable() {
        return aiExecutable;
    }

    public boolean requiresSnapshot() {
        return requiresSnapshot;
    }

    /** 宽松解析：接受 L0..L3 / l1 / 数字 0..3；无法识别时返回 null（调用方按未知工具处理） */
    public static RevocabilityLevel parse(String value) {
        if (value == null) {
            return null;
        }
        String v = value.trim().toUpperCase();
        return switch (v) {
            case "L0", "0" -> L0;
            case "L1", "1" -> L1;
            case "L2", "2" -> L2;
            case "L3", "3" -> L3;
            default -> null;
        };
    }
}
