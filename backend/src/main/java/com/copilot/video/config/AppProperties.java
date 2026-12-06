package com.copilot.video.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(Jwt jwt, Cors cors, Media media, Llm llm, Render render, Stt stt) {
    public record Jwt(String secret, long expirationMinutes) {}
    public record Cors(String allowedOrigins) {}
    public record Media(String storageDir) {}
    public record Llm(String baseUrl, String apiKey, String model) {}
    public record Stt(String apiKey) {}
    public record Render(String ffmpegPath, String ffprobePath, String assetsDir, String exportsDir) {}
}
