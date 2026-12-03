package com.example.ssauc.common.service;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.ObjectMetadata;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.coobird.thumbnailator.Thumbnails;
import net.coobird.thumbnailator.geometry.Positions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

// [REFACTOR] 컨트롤러에 분산되어 있던 S3 이미지 리사이징·업로드·삭제 책임을 전담하는 공통 서비스
@Service
@Slf4j
@RequiredArgsConstructor
public class S3ImageService {

    private final AmazonS3 amazonS3;

    @Value("${aws.s3.bucket}")
    private String bucketName;

    private static final int MAX_FILE_COUNT = 5;
    private static final long MAX_FILE_SIZE = 3 * 1024 * 1024L;

    /**
     * 다중 이미지 리사이징(500x500 PNG) 및 S3 업로드
     */
    public List<String> uploadResizedImages(MultipartFile[] files) {
        if (files == null || files.length == 0) {
            throw new IllegalArgumentException("업로드할 파일이 없습니다.");
        }
        if (files.length > MAX_FILE_COUNT) {
            throw new IllegalArgumentException("최대 5장의 파일만 업로드 가능합니다.");
        }

        List<String> fileUrls = new ArrayList<>();
        for (MultipartFile file : files) {
            if (file.getSize() > MAX_FILE_SIZE) {
                throw new IllegalArgumentException("파일 크기는 3MB를 초과할 수 없습니다.");
            }
            fileUrls.add(uploadSingleResizedImage(file));
        }
        return fileUrls;
    }

    /**
     * [REFACTOR] 단일 이미지 원본 비율 S3 업로드 (프로필 이미지 등 단건 업로드용)
     */
    public String uploadImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("업로드할 파일이 없습니다.");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("파일 크기는 3MB를 초과할 수 없습니다.");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) {
            throw new IllegalArgumentException("이미지 파일만 업로드 가능합니다.");
        }

        try {
            byte[] fileBytes = file.getBytes();
            BufferedImage originalImage = ImageIO.read(new ByteArrayInputStream(fileBytes));
            if (originalImage == null) {
                throw new IllegalArgumentException("유효한 이미지 파일이 아닙니다.");
            }

            String extension = extractSafeExtension(file.getOriginalFilename());
            String fileName = UUID.randomUUID() + extension;

            ObjectMetadata metadata = new ObjectMetadata();
            metadata.setContentLength(fileBytes.length);
            metadata.setContentType(contentType);

            amazonS3.putObject(bucketName, fileName, new ByteArrayInputStream(fileBytes), metadata);
            return amazonS3.getUrl(bucketName, fileName).toString();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("S3 이미지 업로드 처리 중 오류가 발생했습니다.", e);
        }
    }

    private String extractSafeExtension(String originalFilename) {
        if (originalFilename != null && originalFilename.contains(".")) {
            String ext = originalFilename.substring(originalFilename.lastIndexOf(".")).toLowerCase();
            if (ext.matches("\\.(jpg|jpeg|png|gif|webp)")) {
                return ext;
            }
        }
        return ".png";
    }

    private String uploadSingleResizedImage(MultipartFile file) {
        try {
            // [FIX] 한글·공백 파일명 URL 인코딩 오류 및 동시 업로드 덮어쓰기 방지를 위해 UUID 파일명 사용
            String fileName = UUID.randomUUID() + ".png";

            BufferedImage originalImage = ImageIO.read(file.getInputStream());
            // [FIX] 확장자만 이미지로 변경한 비이미지 파일 업로드 시 NPE 방지
            if (originalImage == null) {
                throw new IllegalArgumentException("유효한 이미지 파일이 아닙니다.");
            }

            ByteArrayOutputStream os = new ByteArrayOutputStream();
            Thumbnails.of(originalImage)
                    .size(500, 500)
                    .crop(Positions.CENTER)
                    .outputFormat("png")
                    .toOutputStream(os);

            byte[] resizedImageBytes = os.toByteArray();
            ByteArrayInputStream is = new ByteArrayInputStream(resizedImageBytes);

            ObjectMetadata metadata = new ObjectMetadata();
            metadata.setContentLength(resizedImageBytes.length);
            metadata.setContentType("image/png");

            amazonS3.putObject(bucketName, fileName, is, metadata);
            return amazonS3.getUrl(bucketName, fileName).toString();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("S3 이미지 업로드 처리 중 오류가 발생했습니다.", e);
        }
    }

    /**
     * 콤마(,)로 구분된 S3 이미지 URL 문자열을 받아 일괄 삭제
     */
    public void deleteImages(String commaSeparatedUrls) {
        if (commaSeparatedUrls == null || commaSeparatedUrls.isBlank()) {
            return;
        }
        List<String> urls = Arrays.stream(commaSeparatedUrls.split(","))
                .map(String::trim)
                .filter(url -> !url.isEmpty())
                .toList();
        deleteImages(urls);
    }

    /**
     * S3 이미지 URL 목록을 받아 일괄 삭제 (삭제 실패 시 로그만 남기고 DB 작업에는 영향을 주지 않음)
     */
    public void deleteImages(List<String> fileUrls) {
        if (fileUrls == null || fileUrls.isEmpty()) {
            return;
        }
        for (String fileUrl : fileUrls) {
            deleteSingleImage(fileUrl);
        }
    }

    private void deleteSingleImage(String fileUrl) {
        String fileKey = extractKeyFromUrl(fileUrl);
        if (fileKey == null || fileKey.isBlank()) {
            return;
        }
        try {
            amazonS3.deleteObject(bucketName, fileKey);
            log.info("S3 기존 이미지 삭제 완료: {}", fileKey);
        } catch (Exception e) {
            // [FIX] S3 객체 삭제 실패가 DB 수정/삭제 트랜잭션을 롤백시키지 않도록 예외 격리
            log.error("S3 기존 이미지 삭제 실패 (key={}): {}", fileKey, e.getMessage());
        }
    }

    private String extractKeyFromUrl(String fileUrl) {
        // [FIX] 로컬 기본 이미지(/img/default-profile.png)나 외부 URL은 S3 삭제 대상에서 안전하게 제외
        if (fileUrl == null || !fileUrl.contains(bucketName)) {
            return null;
        }
        try {
            URL url = URI.create(fileUrl).toURL();
            String path = url.getPath();
            String rawKey = path.startsWith("/") ? path.substring(1) : path;
            // [FIX] 기존 한글 파일명이 URL 인코딩(%EC%95%84...)되어 저장된 경우에도 정상 삭제되도록 디코딩 적용
            return URLDecoder.decode(rawKey, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("S3 URL 키 추출 실패 (url={}): {}", fileUrl, e.getMessage());
            return null;
        }
    }
}