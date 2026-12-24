package com.smartcampus.aspect;

import com.smartcampus.annotation.OperationLog;
import com.smartcampus.mapper.OperationLogMapper;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;



@Aspect
@Component
public class OperationLogAspect {

    /** params 列为 varchar(1000)，超长会直接导致日志落库失败（异常被吞掉，日志静默丢失） */
    private static final int PARAMS_MAX_LENGTH = 1000;

    private final OperationLogMapper operationLogMapper;

    public OperationLogAspect(OperationLogMapper operationLogMapper) {
        this.operationLogMapper = operationLogMapper;
    }

    @Around("@annotation(operationLog)")
    public Object around(ProceedingJoinPoint joinPoint, OperationLog operationLog) throws Throwable {
        long startedAt = System.nanoTime();
        Throwable error = null;
        try {
            return joinPoint.proceed();
        } catch (Throwable t) {
            error = t;
            throw t;
        } finally {
            // 审计要求：业务抛异常也要落库，并记录耗时与异常类型
            long costMs = (System.nanoTime() - startedAt) / 1_000_000L;
            saveLog(joinPoint, operationLog.value(), costMs, error);
        }
    }

    private void saveLog(ProceedingJoinPoint joinPoint, String operation, long costMs, Throwable error) {
        try {
            MethodSignature signature = (MethodSignature) joinPoint.getSignature();
            com.smartcampus.entity.OperationLog log = new com.smartcampus.entity.OperationLog();
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null) {
                log.setUsername(auth.getName());
            }
            log.setOperation(operation);
            log.setMethod(signature.getDeclaringTypeName() + "." + signature.getName());
            Object[] args = joinPoint.getArgs();
            String params = "[已隐藏]";
            if (args.length > 0 && args[0] instanceof Long id) params = "[" + id + ", 已隐藏]";
            if (args.length > 1 && args[0] instanceof Long id && args[1] instanceof Long course) params = "[" + id + ", " + course + "]";
            if (args.length > 0 && args[0] instanceof com.smartcampus.dto.ApprovalSubmitRequest request
                    && java.util.Set.of("LEAVE", "DEFER", "COURSE_ADD", "COURSE_DROP")
                        .contains(String.valueOf(request.getType()))) params = request.getType();
            if (error != null) {
                params = params + " EX:" + error.getClass().getName();
            }
            if (params.length() > PARAMS_MAX_LENGTH) {
                params = params.substring(0, PARAMS_MAX_LENGTH);
            }
            log.setParams(params);
            log.setCostMs((int) Math.min(costMs, Integer.MAX_VALUE));
            operationLogMapper.insert(log);
        } catch (Exception e) {
            // 日志记录失败不影响业务
        }
    }
}
