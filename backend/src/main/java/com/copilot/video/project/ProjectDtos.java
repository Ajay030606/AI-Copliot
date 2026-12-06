package com.copilot.video.project;

import jakarta.validation.constraints.*;

import java.time.OffsetDateTime;
import java.util.UUID;

public final class ProjectDtos {
    private ProjectDtos() {}

    public record ProjectRequest(
            @NotBlank @Size(max = 160) String name,
            @Size(max = 2000) String description,
            @Min(16) @Max(7680) Integer width,
            @Min(16) @Max(4320) Integer height,
            @DecimalMin("1.0") @DecimalMax("240.0") Double frameRate,
            ProjectStatus status) {}

    public record ProjectResponse(
            UUID id, String name, String description, int width, int height, double frameRate,
            ProjectStatus status, long mediaCount, long clipCount, OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
}
