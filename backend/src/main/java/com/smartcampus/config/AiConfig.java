package com.smartcampus.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * AI 模块线程配置:SSE 流式对话专用线程池
 */
@Configuration
public class AiConfig {

    @Bean(destroyMethod = "shutdown")
    public ExecutorService aiChatExecutor() {
        return Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "ai-chat");
            t.setDaemon(true);
            return t;
        });
    }
}
