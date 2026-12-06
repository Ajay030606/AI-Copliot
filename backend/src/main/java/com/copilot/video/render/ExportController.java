package com.copilot.video.render;

import com.copilot.video.common.ApiException;
import com.copilot.video.render.ExportService.ExportResponse;
import com.copilot.video.security.AuthUser;
import com.copilot.video.security.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class ExportController {
    private final ExportService service;
    private final ExportJobRepository jobs;
    private final JwtService jwt;
    private final FfmpegService ffmpeg;

    @PostMapping("/projects/{projectId}/exports")
    @ResponseStatus(HttpStatus.CREATED)
    public ExportResponse start(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        return service.start(projectId, user.id());
    }

    @GetMapping("/projects/{projectId}/exports")
    public List<ExportResponse> list(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        return service.list(projectId, user.id());
    }

    @GetMapping("/projects/{projectId}/exports/{jobId}/download-url")
    public Map<String, String> downloadUrl(@PathVariable UUID projectId, @PathVariable UUID jobId, @AuthenticationPrincipal AuthUser user) {
        ExportJob job = service.getOwned(projectId, jobId, user.id());
        if (job.getStatus() != ExportJob.Status.COMPLETED) throw new ApiException(HttpStatus.CONFLICT, "Export is not finished");
        return Map.of("url", "/api/exports/" + jobId + "/download?st=" + jwt.createStreamToken(user.id(), jobId));
    }

    @GetMapping("/exports/{jobId}/download")
    public ResponseEntity<Resource> download(@PathVariable UUID jobId, @RequestParam(name = "st", required = false) String st) {
        if (st == null || !jwt.isValidStreamToken(st, jobId)) throw ApiException.notFound("Export");
        ExportJob job = jobs.findById(jobId).filter(j -> j.getStatus() == ExportJob.Status.COMPLETED)
                .orElseThrow(() -> ApiException.notFound("Export"));
        Path file = service.outputPath(job);
        if (!Files.exists(file)) throw ApiException.notFound("Export file");
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("video/mp4"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("export-" + jobId + ".mp4").build().toString())
                .body(new FileSystemResource(file));
    }

    @GetMapping("/assets/fire")
    public ResponseEntity<Resource> fireAsset(@RequestParam(required = false) String variant) {
        if ("webp".equals(variant) && Files.exists(ffmpeg.fireWebpPreview())) {
            return ResponseEntity.ok().contentType(MediaType.parseMediaType("image/webp"))
                    .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                    .body(new FileSystemResource(ffmpeg.fireWebpPreview()));
        }
        if ("alpha".equals(variant)) {
            Path file = ffmpeg.ensureFireAlphaPreview();
            if (!Files.exists(file)) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Fire preview is still preparing");
            return ResponseEntity.ok().contentType(MediaType.parseMediaType("video/webm"))
                    .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                    .body(new FileSystemResource(file));
        }
        return asset(ffmpeg.fireAsset(), variant, "Fire asset");
    }

    @GetMapping("/assets/smoke")
    public ResponseEntity<Resource> smokeAsset(@RequestParam(required = false) String variant) {
        return asset(ffmpeg.smokeAsset(), variant, "Smoke asset");
    }

    @GetMapping("/assets/title-font")
    public ResponseEntity<Resource> titleFont() {
        Path file = ffmpeg.titleFont();
        if (!Files.exists(file)) throw ApiException.notFound("Title font");
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("font/ttf"))
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=604800, immutable")
                .body(new FileSystemResource(file));
    }

    private ResponseEntity<Resource> asset(Path full, String variant, String name) {
        Path file = "preview".equals(variant) && Files.exists(ffmpeg.previewOf(full)) ? ffmpeg.previewOf(full) : full;
        if (!Files.exists(file)) throw ApiException.notFound(name);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("video/mp4"))
                .header(HttpHeaders.CACHE_CONTROL, file.equals(full) && "preview".equals(variant) ? "no-cache" : "public, max-age=86400")
                .body(new FileSystemResource(file));
    }
}
