package com.example.ssauc.user.recommendation.service;

import com.example.ssauc.common.service.GeminiApiClient;
import com.example.ssauc.user.recommendation.dto.RecommendationDto;
import com.example.ssauc.user.recommendation.repository.RecommendRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.stream.Collectors;
@Service
@Slf4j
@RequiredArgsConstructor
public class RecommendationService {

    private final RecommendRepository recommendRepository;
    private final ObjectMapper objectMapper;
    private final GeminiApiClient geminiApiClient; // 기존 RestTemplate 직접 생성 및 openaiApiKey 제거 후 GeminiApiClient 주입

    /**
     * 현재 상품과 비슷한 상품 추천 메소드
     * @param currentProductId 현재 상세 페이지에서 보고 있는 상품 ID
     * @return 현재 상품과 비슷한 상품 리스트
     */
    // [PERF] 동일 상품 재조회 시 DB 전체 후보군 조회 및 Gemini API 중복 호출 방지를 위해 Redis 캐싱 적용 (빈 결과는 캐싱 제외)
    @Cacheable(value = "similarProducts", key = "#currentProductId", unless = "#result == null || #result.isEmpty()")
    public List<RecommendationDto> getSimilarProducts(Long currentProductId) {
        // 전체 후보 상품 조회 (필요하다면 조건 추가)
        List<RecommendationDto> products = recommendRepository.findRecommendProductsWithoutLogin();

        // 현재 상품 정보 추출
        RecommendationDto currentProduct = products.stream()
                .filter(p -> p.getProductId().equals(currentProductId))
                .findFirst()
                .orElse(null);
        if (currentProduct == null) {
            return Collections.emptyList();
        }

        // 현재 상품은 제외
        List<RecommendationDto> candidateProducts = products.stream()
                .filter(p -> !p.getProductId().equals(currentProductId))
                .collect(Collectors.toList());

        // 현재 상품 정보를 별도로 기재 (원하는 경우, productRepository에서 조회할 수 있음)
        // 여기서는 간단히 currentProductId만 활용
        String prompt = buildSimilarPrompt(candidateProducts, currentProduct);

        try {
            // callGptApi() 대신 GeminiApiClient 호출 (Thinking 토큰 고려하여 maxOutputTokens 500 설정)
            String aiResponseText = geminiApiClient.generateContent(
                    "너는 상품 추천 전문가야.",
                    prompt,
                    0.7,
                    500
            );

            List<Long> similarIds = parseRecommendedIds(aiResponseText);

            // 추천된 ID와 일치하는 상품만 필터링
            return candidateProducts.stream()
                    .filter(p -> similarIds.contains(p.getProductId()))
                    .collect(Collectors.toList());
        } catch (Exception e) {
            // 외부 AI API 장애 시 상세 페이지(/bid/bid) 전체가 실패하지 않도록 빈 리스트 반환 (장애 격리)
            log.error("유사 상품 추천 AI 호출 실패 (productId={}): {}", currentProductId, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 비슷한 상품 추천을 위한 프롬프트 구성
     * @param products 후보 상품 목록
     * @return AI에 전달할 프롬프트 문자열
     */

    private String buildSimilarPrompt(List<RecommendationDto> products, RecommendationDto currentProduct) {
        StringBuilder sb = new StringBuilder();
        sb.append("현재 상품 정보:\n");
        sb.append("상품명: ").append(currentProduct.getName()).append("\n");
        sb.append("설명: ").append(currentProduct.getDescription()).append("\n\n");
        sb.append("후보 상품 목록 중에서 현재 상품의 제목과 설명이 가장 유사한 상위 5개 상품의 제품 ID만을 오직 JSON 배열 형식으로 출력해 주세요.\n");
        sb.append("출력 예: [1,3,5,8,11]. 추가 텍스트나 설명은 전혀 포함하지 말아 주세요.\n");
        sb.append("후보 상품 목록 (각 행은 '제품ID, 상품명, 설명' 형식):\n");
        for (RecommendationDto product : products) {
            sb.append(product.getProductId())
                    .append(", ")
                    .append(product.getName())
                    .append(", ")
                    .append(product.getDescription())
                    .append("\n");
        }

        return sb.toString();
    }

    private List<Long> parseRecommendedIds(String aiResponseText) {
        try {
            // GeminiApiClient가 이미 텍스트 본문을 추출해 반환하므로 불필요한 choices JSON 탐색 제거
            String content = aiResponseText.trim();

            if (content.startsWith("```")) {
                int firstNewLine = content.indexOf("\n");
                if (firstNewLine != -1) {
                    content = content.substring(firstNewLine).trim();
                }
                if (content.endsWith("```")) {
                    content = content.substring(0, content.lastIndexOf("```")).trim();
                }
            }

            // 정제된 문자열은 이제 [5,6,8,15,12] 형식의 순수 JSON 배열이어야 함.
            JsonNode jsonArray = objectMapper.readTree(content);
            List<Long> result = new ArrayList<>();
            if (jsonArray.isArray()) {
                for (JsonNode jsonNode : jsonArray) {
                    result.add(jsonNode.asLong());
                }
            }
            return result;
        } catch (Exception e) {
            // printStackTrace 대신 로그 출력으로 개선
            log.error("추천 상품 ID JSON 파싱 실패: {}", aiResponseText, e);
            return Collections.emptyList();
        }
    }
}

