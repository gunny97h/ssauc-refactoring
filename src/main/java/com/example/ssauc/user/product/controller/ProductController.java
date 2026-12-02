package com.example.ssauc.user.product.controller;

import com.example.ssauc.common.service.S3ImageService; // [REFACTOR] 공통 S3ImageService import 추가
import com.example.ssauc.user.login.entity.Users;
import com.example.ssauc.user.login.util.TokenExtractor;
import com.example.ssauc.user.product.dto.ProductInsertDto;
import com.example.ssauc.user.product.dto.ProductUpdateDto;
import com.example.ssauc.user.product.entity.Product;
import com.example.ssauc.user.product.service.ProductService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j; // [REFACTOR] 예외 로깅을 위한 Slf4j 추가
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
@Slf4j // [REFACTOR] 로거 추가
@RequestMapping("/product")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;

    // [REFACTOR] AmazonS3 직접 의존성 및 bucketName 설정을 제거하고 전담 S3ImageService 주입
    private final S3ImageService s3ImageService;

    private final TokenExtractor tokenExtractor;

    // GET: 상품 등록 페이지
    @GetMapping("/insert")
    public String insertPage(HttpServletRequest request, Model model) {
        Users user = tokenExtractor.getUserFromToken(request);
        if (user == null) {
            return "redirect:/login";
        }
        Users latestUser = productService.getCurrentUser(user.getEmail());
        model.addAttribute("user", latestUser);
        return "product/insert";
    }

    // POST: 상품 등록 처리 (AJAX로 호출)
    @PostMapping("/insert")
    @ResponseBody
    public ResponseEntity<String> insertProduct(@RequestBody ProductInsertDto productInsertDto, HttpServletRequest request) {
        Users user = tokenExtractor.getUserFromToken(request);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("로그인이 필요합니다.");
        }
        Users latestUser = productService.getCurrentUser(user.getEmail());
        productService.insertProduct(productInsertDto, latestUser);
        return ResponseEntity.ok("상품 등록 성공!");
    }

    // 다중 파일 업로드
    @PostMapping("/uploadMultiple")
    @ResponseBody
    public ResponseEntity<?> uploadMultipleFiles(@RequestParam("files") MultipartFile[] files) {
        // [REFACTOR] 이미지 리사이징 및 S3 업로드 책임을 S3ImageService로 위임
        try {
            List<String> fileUrls = s3ImageService.uploadResizedImages(files);
            String joinedUrls = String.join(",", fileUrls);
            Map<String, String> response = new HashMap<>();
            response.put("urls", joinedUrls);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
        } catch (Exception e) {
            log.error("상품 이미지 S3 업로드 실패: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("파일 업로드 실패: " + e.getMessage());
        }
    }

    @GetMapping("/update")
    public String updatePage(@RequestParam("productId") Long productId, HttpServletRequest request, Model model) {
        Users user = tokenExtractor.getUserFromToken(request);
        if (user == null) {
            return "redirect:/login";
        }
        Users latestUser = productService.getCurrentUser(user.getEmail());

        // 판매자 여부 체크 (product의 seller와 사용자 일치 여부)
        Product product = productService.getProductById(productId);
        if (!product.getSeller().getUserId().equals(latestUser.getUserId())) {
            return "redirect:/bid?productId=" + productId;
        }
        model.addAttribute("product", product);
        // 카테고리 리스트도 전달 (update.html에서 select 옵션용)
        model.addAttribute("categories", productService.getAllCategories());
        return "product/update";
    }

    @PostMapping("/update")
    @ResponseBody
    public ResponseEntity<String> updateProduct(@RequestBody ProductUpdateDto dto, HttpServletRequest request) {
        Users user = tokenExtractor.getUserFromToken(request);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("로그인이 필요합니다.");
        }
        Users latestUser = productService.getCurrentUser(user.getEmail());
        // 입찰 중인 상품은 수정할 수 없음
        if (productService.hasBids(dto.getProductId())) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("이미 입찰중이라 수정이 불가능합니다.");
        }
        productService.updateProduct(dto, latestUser);
        return ResponseEntity.ok("상품 수정 성공!");
    }

    @PostMapping("/delete")
    @ResponseBody
    public ResponseEntity<String> deleteProduct(@RequestBody Map<String, Long> payload, HttpServletRequest request) {
        Users user = tokenExtractor.getUserFromToken(request);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("로그인이 필요합니다.");
        }
        Users latestUser = productService.getCurrentUser(user.getEmail());

        Long productId = payload.get("productId");
        if (productService.hasBids(productId)) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body("이미 입찰중이라 삭제가 불가능합니다.");
        }
        productService.deleteProduct(productId, latestUser);
        return ResponseEntity.ok("상품 삭제 성공!");
    }

}