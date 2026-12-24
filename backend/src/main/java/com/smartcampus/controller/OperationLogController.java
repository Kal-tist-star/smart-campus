package com.smartcampus.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartcampus.common.Result;
import com.smartcampus.entity.OperationLog;
import com.smartcampus.mapper.OperationLogMapper;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/log")
@PreAuthorize("hasRole('ADMIN')")
public class OperationLogController {

    /** 前端 el-date-picker 的 value-format 即此格式 */
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final OperationLogMapper operationLogMapper;

    public OperationLogController(OperationLogMapper operationLogMapper) {
        this.operationLogMapper = operationLogMapper;
    }

    /**
     * 操作日志分页查询（任务8）：在原有分页基础上增加用户名、操作类型、时间范围三个筛选条件。
     * 条件为空则忽略；时间串支持 "yyyy-MM-dd HH:mm:ss" 与 ISO "yyyy-MM-ddTHH:mm:ss"（含毫秒）。
     */
    @GetMapping("/page")
    public Result<Page<OperationLog>> page(@RequestParam(defaultValue = "1") long pageNum,
                                           @RequestParam(defaultValue = "10") long pageSize,
                                           @RequestParam(required = false) String username,
                                           @RequestParam(required = false) String operation,
                                           @RequestParam(required = false) String startTime,
                                           @RequestParam(required = false) String endTime) {
        LocalDateTime start = parseTime(startTime);
        LocalDateTime end = parseTime(endTime);

        long current = pageNum < 1 ? 1 : pageNum;
        long size = pageSize < 1 ? 10 : Math.min(pageSize, 200);

        LambdaQueryWrapper<OperationLog> wrapper = new LambdaQueryWrapper<OperationLog>()
                .like(StringUtils.hasText(username), OperationLog::getUsername, trim(username))
                .like(StringUtils.hasText(operation), OperationLog::getOperation, trim(operation))
                .ge(start != null, OperationLog::getCreateTime, start)
                .le(end != null, OperationLog::getCreateTime, end)
                .orderByDesc(OperationLog::getCreateTime)
                .orderByDesc(OperationLog::getId);

        return Result.ok(operationLogMapper.selectPage(new Page<>(current, size), wrapper));
    }

    /** 解析时间参数：空串 -> null；格式不合法抛 IllegalArgumentException，由全局异常处理映射为 HTTP 400 */
    private LocalDateTime parseTime(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String text = value.trim();
        try {
            return text.indexOf('T') >= 0
                    ? LocalDateTime.parse(text)
                    : LocalDateTime.parse(text, TIME_FORMATTER);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("时间格式应为 yyyy-MM-dd HH:mm:ss");
        }
    }

    private String trim(String value) {
        return value == null ? null : value.trim();
    }
}
