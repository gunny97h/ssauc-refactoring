package com.example.ssauc.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import java.time.Duration;

// RestTemplate 빈 등록
@Configuration
public class AppConfig {
    @Bean
    public RestTemplate restTemplate() {
        // [PERF] 외부 API(Gemini, PortOne, 스마트택배) 장애·지연 시 스레드 무한 대기를 차단하기 위해 연결, 응답 타임아웃 설정
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(15));
        return new RestTemplate(factory);
    }
}