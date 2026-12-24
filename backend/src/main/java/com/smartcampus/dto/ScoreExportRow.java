package com.smartcampus.dto;

import com.alibaba.excel.annotation.ExcelProperty;
import com.alibaba.excel.annotation.write.style.ColumnWidth;
import lombok.Data;

@Data
@ColumnWidth(18)
public class ScoreExportRow {
    @ExcelProperty("学号")
    private String studentNo;

    @ExcelProperty("姓名")
    private String studentName;

    @ExcelProperty("课程名称")
    private String courseName;

    @ExcelProperty("学期")
    private String semester;

    @ExcelProperty("学分")
    private Double credit;

    @ExcelProperty("成绩")
    private String score;

    @ExcelProperty("成绩类型")
    private String scoreType;
}
