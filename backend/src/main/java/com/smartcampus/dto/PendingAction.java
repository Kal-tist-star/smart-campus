package com.smartcampus.dto;

import lombok.Data;

/**
 * 待用户确认的写操作。AI 只产出此结构，不直接执行；
 * 用户在前端确认后，由前端调用平台既有接口完成。
 */
@Data
public class PendingAction {

    /** 动作类型，目前为 DROP_COURSE */
    private String type;

    /** 给用户看的确认文案，如「确定要退掉《数据结构》(3 学分) 吗？」 */
    private String summary;

    /** 影响提示，如「退课后本学期剩 12 学分」 */
    private String impact;

    /** 前端确认后应调用的接口 */
    private String confirmApi;

    /** 调用参数（前端直接透传） */
    private Long studentId;

    private Long courseId;

    public PendingAction() {
    }

    public PendingAction(String type, String summary, String impact,
                         String confirmApi, Long studentId, Long courseId) {
        this.type = type;
        this.summary = summary;
        this.impact = impact;
        this.confirmApi = confirmApi;
        this.studentId = studentId;
        this.courseId = courseId;
    }
}
