package com.copilot.video.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(Jwt jwt, Cors cors, Media media) {
    public record Jwt(String secret, long expirationMinutes) {}
    public record Cors(String allowedOrigins) {}
    public record Media(String storageDir) {}
}
