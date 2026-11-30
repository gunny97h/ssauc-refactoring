package com.example.ssauc.user.mypage.service;

import com.example.ssauc.common.service.GeminiApiClient;
import com.example.ssauc.user.login.entity.Users;
import com.example.ssauc.user.login.repository.UsersRepository;
import com.example.ssauc.user.pay.entity.Review;
import com.example.ssauc.user.pay.repository.ReviewRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
public class ReviewSummaryService {

    private final ReviewRepository reviewRepository;
    private final UsersRepository usersRepository;
    private final GeminiApiClient geminiApiClient; // 기존 RestTemplate 및 openaiApiKey 제거 후 GeminiApiClient 주입

    // 특정 유저의 리뷰가 5개 이상이면, 리뷰 내용을 모아서 Gemini API를 통해 요약한 후,
    // Users 테이블의 reviewSummary 필드를 업데이트함.
    public void updateReviewSummaryForUser(Long userId) {
        // 1. 해당 유저의 리뷰 수 확인
        Long reviewCount = reviewRepository.countByReviewee_UserId(userId);

        if (reviewCount < 5) {
            // 리뷰가 5개 미만이면 요약하지 않음
            return;
        }

        // 2. 최대 5개의 리뷰 내용 가져오기
        List<Review> reviews = reviewRepository.findTop5ByReviewee_UserIdOrderByCreatedAtDesc(userId);

        List<String> comments = reviews.stream()
                .map(Review::getComment)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        if (comments.isEmpty()) {
            return;
        }
        String joinedComments = String.join("\n", comments);

        // 3. AI에 보낼 프롬프트 구성 (예: 한국어 2-3문장 요약 요청)
        String prompt = "':'뒤의 내용들은 중고 경매 플랫폼에서 한 유저에 대한 여려 유저들의 리뷰 내용이야, " +
                "해당 유저에 대한 리뷰를 한국어로 2-3문장으로 요약해줘." +
                "중복되는 표현은 하지 말고" +
                "서로 모순되는 표현도 없었으면 좋겠어." +
                "한 명의 유저가 작성한 것처럼 자연스럽게 요약본을 만들어줘. :\n" + joinedComments;

        // 4. 기존 RestTemplate 직접 호출 및 응답 Map 파싱을 GeminiApiClient 호출 + 예외 격리로 대체
        String summary;
        try {
            summary = geminiApiClient.generateContent(null, prompt, 0.7, 500);
            if (summary == null || summary.isBlank()) {
                log.warn("Gemini 리뷰 요약 응답이 비어 있습니다. (userId={})", userId);
                return;
            }
        } catch (Exception e) {
            log.error("Gemini 리뷰 요약 API 호출 실패 (userId={}): {}", userId, e.getMessage());
            return;
        }

        // 5. Users 테이블에 요약 결과 저장
        Optional<Users> userOpt = usersRepository.findById(userId);
        if (userOpt.isPresent()) {
            Users user = userOpt.get();
            user.setReviewSummary(summary);
            usersRepository.save(user);
        }
    }
}
