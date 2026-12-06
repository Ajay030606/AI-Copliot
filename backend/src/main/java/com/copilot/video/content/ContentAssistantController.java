package com.copilot.video.content;

import com.copilot.video.ai.LlmClient;
import com.copilot.video.common.ApiException;
import com.copilot.video.content.ContentAssistantService.GeneratedContent;
import com.copilot.video.content.ContentAssistantService.Platform;
import com.copilot.video.content.ContentAssistantService.Tone;
import com.copilot.video.project.ProjectService;
import com.copilot.video.security.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api/projects/{projectId}/content")
@RequiredArgsConstructor
public class ContentAssistantController {
    private final ProjectService projects;
    private final ContentAssistantService assistant;
    private final LlmClient llm;

    public record GenerateRequest(@NotBlank @Size(max = 20) String platform,
                                  @NotBlank @Size(max = 20) String tone,
                                  @NotBlank @Size(max = 2000) String topic) {}

    public record GenerateResponse(String platform, String tone, List<String> captions, List<String> titles,
                                   String description, List<String> hashtags, String model) {}

    @PostMapping("/generate")
    public GenerateResponse generate(@PathVariable UUID projectId, @Valid @RequestBody GenerateRequest request,
                                     @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        if (!llm.isConfigured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI content generation is not configured");
        }
        Platform platform = parsePlatform(request.platform());
        Tone tone = parseTone(request.tone());
        try {
            GeneratedContent content = assistant.generate(platform, tone, request.topic());
            return new GenerateResponse(platform.name().toLowerCase(Locale.ROOT), tone.name().toLowerCase(Locale.ROOT),
                    content.captions(), content.titles(), content.description(), content.hashtags(), content.model());
        } catch (LlmClient.LlmException e) {
            HttpStatus status = e.getMessage().contains("credits exhausted") ? HttpStatus.PAYMENT_REQUIRED : HttpStatus.BAD_GATEWAY;
            throw new ApiException(status, e.getMessage());
        }
    }

    private static Platform parsePlatform(String value) {
        try {
            return Platform.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            throw ApiException.badRequest("Platform must be instagram or youtube");
        }
    }

    private static Tone parseTone(String value) {
        try {
            return Tone.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            throw ApiException.badRequest("Tone must be professional, funny, motivational or casual");
        }
    }
}
