package com.smartcampus.scheduler;

import com.smartcampus.service.WarningService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 学业预警定时任务：每天 08:00 扫描全校学生成绩并生成预警。
 *
 * <p>注：{@code @EnableScheduling} 已在 SmartCampusApplication 上开启，这里不重复声明。
 * Spring 默认调度线程池单线程，一次未捕获的异常会让后续调度停摆，因此这里必须吞掉异常。</p>
 */
@Slf4j
@Component
public class WarningScheduler {

    private final WarningService warningService;

    public WarningScheduler(WarningService warningService) {
        this.warningService = warningService;
    }

    @Scheduled(cron = "0 0 8 * * *")
    public void dailyCheck() {
        long start = System.currentTimeMillis();
        try {
            Map<String, Object> summary = warningService.checkAndGenerate(null);
            log.info("学业预警定时任务完成: {} 耗时={}ms", summary,
                    System.currentTimeMillis() - start);
        } catch (Exception e) {
            log.error("学业预警定时任务执行失败", e);
        }
    }
}
