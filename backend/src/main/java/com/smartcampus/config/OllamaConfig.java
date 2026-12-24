package com.smartcampus.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class OllamaConfig {

    @Value("${ollama.base-url}")
    private String baseUrl;

    @Bean
    public RestClient ollamaRestClient(RestClient.Builder builder) {
        // 不带超时的 RestClient 会被卡住的 Ollama 拖死整条问答链路(索引重建期尤其明显)
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3_000);
        factory.setReadTimeout(120_000);
        return builder.baseUrl(baseUrl).requestFactory(factory).build();
    }
}
