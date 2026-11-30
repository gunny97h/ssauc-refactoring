package com.example.ssauc.user.contact.service;

import com.example.ssauc.common.service.GeminiApiClient;
import com.example.ssauc.user.contact.dto.Chatbot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class ChatbotService {
    // 기존 openaiApiKey 대신 공통 GeminiApiClient 주입
    private final GeminiApiClient geminiApiClient;

    /**
     * 사용자 메시지를 Gemini API로 보내고, 결과를 받아서 반환
     */
    public Chatbot processUserMessage(String userMessage) {

        try {
            // OpenAiService 라이브러리 호출 대신 GeminiApiClient 호출로 교체
            String reply = geminiApiClient.generateContent(
                    null,
                    userMessage,
                    0.8,
                    800
            );

            if (reply == null || reply.isBlank()) {
                return Chatbot.builder()
                        .sender("BOT")
                        .message("죄송합니다. 답변을 생성할 수 없었습니다.")
                        .build();
            }

            return Chatbot.builder()
                    .sender("BOT")
                    .message(reply.trim())
                    .build();
        } catch (Exception e) {
            // 외부 API 장애 시 서버 오류 전파를 막고 기본 안내 메시지 반환 (Fallback)
            log.error("Gemini 챗봇 응답 생성 실패: {}", e.getMessage(), e);
            return Chatbot.builder()
                    .sender("BOT")
                    .message("죄송합니다. 현재 AI 상담 연결이 원활하지 않습니다. 잠시 후 다시 시도해 주세요.")
                    .build();
        }
    }
}