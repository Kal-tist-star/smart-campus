package com.smartcampus.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.smartcampus.entity.Selection;

import java.math.BigDecimal;

public interface SelectionService extends IService<Selection> {
    int MAX_CREDIT = 30;

    void selectCourse(Long studentId, Long courseId);

    /** 补选审批通过后使用：仍校验重复/冲突/学分上限，但允许容量已满时越权选入 */
    void selectCourseWithOverride(Long studentId, Long courseId);

    void dropCourse(Long studentId, Long courseId);

    void enterScore(Long selectionId, BigDecimal score, String scoreType);

    double getGpa(Long studentId);
}
