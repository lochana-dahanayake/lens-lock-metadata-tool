package com.lenslock.controller;

import com.anthropic.errors.AnthropicException;
import com.lenslock.forensics.Bytes;
import com.lenslock.model.AiInsight;
import com.lenslock.model.AnalysisReport;
import com.lenslock.service.AiInsightService;
import com.lenslock.service.AnalysisService;
import com.lenslock.service.ElaService;
import com.lenslock.service.PreviewService;
import com.lenslock.service.SanitizeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = {"http://localhost:5173", "http://127.0.0.1:5173"},
        exposedHeaders = {HttpHeaders.CONTENT_DISPOSITION, "X-LensLock-Lossless", "X-LensLock-Removed"})
public class ImageController {

    private static final Logger log = LoggerFactory.getLogger(ImageController.class);

    private final AnalysisService analysis;
    private final SanitizeService sanitizer;
    private final ElaService ela;
    private final AiInsightService ai;
    private final PreviewService previews;

    public ImageController(AnalysisService analysis, SanitizeService sanitizer, ElaService ela, AiInsightService ai,
                           PreviewService previews) {
        this.analysis = analysis;
        this.sanitizer = sanitizer;
        this.ela = ela;
        this.ai = ai;
        this.previews = previews;
    }

    /** Which optional engines are active on this server. */
    @GetMapping("/capabilities")
    public AnalysisReport.Engines capabilities() {
        return analysis.engines();
    }

    @PostMapping("/images/analyze")
    public AnalysisReport analyze(@RequestParam("image") MultipartFile file) throws IOException {
        return analysis.analyze(file.getOriginalFilename(), file.getBytes());
    }

    /** Returns a copy with metadata removed. Pixels are untouched for JPEG, PNG and WebP. */
    @PostMapping("/images/sanitize")
    public ResponseEntity<byte[]> sanitize(@RequestParam("image") MultipartFile file,
                                           @RequestParam(defaultValue = "true") boolean keepOrientation,
                                           @RequestParam(defaultValue = "true") boolean keepColorProfile) throws IOException {
        SanitizeService.Result result = sanitizer.sanitize(file.getOriginalFilename(), file.getBytes(),
                new SanitizeService.Options(keepOrientation, keepColorProfile));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(result.filename(), StandardCharsets.UTF_8).build().toString())
                .header("X-LensLock-Lossless", String.valueOf(result.lossless()))
                .header("X-LensLock-Removed", String.join(" | ", result.removed()).replaceAll("[^\\x20-\\x7E]", "?"))
                .contentType(MediaType.parseMediaType(result.mimeType()))
                .body(result.bytes());
    }

    /** Error Level Analysis heat map as a PNG. */
    @PostMapping(value = "/images/ela", produces = MediaType.IMAGE_PNG_VALUE)
    public byte[] errorLevels(@RequestParam("image") MultipartFile file) throws IOException {
        return ela.errorLevels(file.getBytes());
    }

    /** What the visible content reveals. Sends the image to the Claude API; only runs on request. */
    @PostMapping("/images/insight")
    public AiInsight insight(@RequestParam("image") MultipartFile file) throws IOException {
        return ai.inspect(file.getOriginalFilename(), file.getBytes());
    }

    /** An upright JPEG of files browsers cannot show, such as RAW and TIFF. */
    @PostMapping(value = "/images/preview", produces = MediaType.IMAGE_JPEG_VALUE)
    public byte[] preview(@RequestParam("image") MultipartFile file) throws IOException {
        // Full size, because this JPEG is also what a clean copy of a RAW file is made from.
        BufferedImage img = previews.render(file.getOriginalFilename(), file.getBytes(), 0);
        if (img == null) img = previews.render(file.getOriginalFilename(), file.getBytes(), 4096);
        if (img == null) throw new UnsupportedOperationException("This file holds no picture that can be shown.");
        return Bytes.encodeJpeg(img, 0.92f);
    }

    @ExceptionHandler({IllegalArgumentException.class, UnsupportedOperationException.class})
    ResponseEntity<Map<String, String>> unsupported(RuntimeException e) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, e.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Map<String, String>> unavailable(IllegalStateException e) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, String>> tooLarge(MaxUploadSizeExceededException e) {
        return error(HttpStatus.CONTENT_TOO_LARGE, "That file is larger than the 100 MB upload limit.");
    }

    @ExceptionHandler(AnthropicException.class)
    ResponseEntity<Map<String, String>> aiFailed(AnthropicException e) {
        log.warn("AI analysis failed", e);
        return error(HttpStatus.BAD_GATEWAY, "AI analysis failed: " + e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> failed(Exception e) {
        log.error("Request failed", e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong while processing this file.");
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("error", message));
    }
}
