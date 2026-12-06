package com.copilot.video.health;

import com.copilot.video.config.AppProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.SpringBootVersion;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/health")
@RequiredArgsConstructor
public class HealthController {
    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final com.copilot.video.ai.LlmClient llm;
    private final com.copilot.video.render.FfmpegService ffmpeg;

    @org.springframework.beans.factory.annotation.Value("${spring.servlet.multipart.max-file-size}")
    private org.springframework.util.unit.DataSize maxUpload;

    @GetMapping
    public ResponseEntity<Map<String, Object>> health() {
        Map<String, Object> db = new LinkedHashMap<>();
        boolean dbUp;
        try {
            String version = jdbc.queryForObject("SHOW server_version", String.class);
            Integer migrations = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM flyway_schema_history WHERE success = true", Integer.class);
            db.put("status", "UP");
            db.put("engine", "PostgreSQL");
            db.put("version", version);
            db.put("appliedMigrations", migrations);
            dbUp = true;
        } catch (Exception e) {
            db.put("status", "DOWN");
            db.put("error", e.getClass().getSimpleName());
            dbUp = false;
        }
        Path storage = Path.of(props.media().storageDir());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", dbUp ? "UP" : "DOWN");
        body.put("service", "ai-video-copilot-backend");
        body.put("springBootVersion", SpringBootVersion.getVersion());
        body.put("javaVersion", System.getProperty("java.version"));
        body.put("database", db);
        body.put("mediaStorage", Map.of("status", Files.isWritable(storage) ? "UP" : "DOWN", "maxUploadBytes", maxUpload.toBytes()));
        body.put("aiEngine", llm.isConfigured() ? Map.of("status", "CONFIGURED", "model", llm.model()) : Map.of("status", "NOT_CONFIGURED"));
        body.put("renderEngine", ffmpeg.version() != null
                ? Map.of("status", "UP", "engine", "FFmpeg", "version", ffmpeg.version(), "fireAsset", Files.exists(ffmpeg.fireAsset()) ? "READY" : "GENERATING")
                : Map.of("status", "DOWN"));
        body.put("timestamp", OffsetDateTime.now());
        return ResponseEntity.status(dbUp ? 200 : 503).body(body);
    }
}
