package com.copilot.video.transcript;

import com.copilot.video.security.AuthUser;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/projects/{projectId}/media/{mediaId}/transcript")
@RequiredArgsConstructor
public class TranscriptController {
    private final TranscriptService service;

    public record StartRequest(@Size(max = 8) String language) {}

    public record EditRequest(@Size(max = 2000) String text) {}

    @GetMapping
    public TranscriptService.TranscriptResponse get(@PathVariable UUID projectId, @PathVariable UUID mediaId, @AuthenticationPrincipal AuthUser user) {
        return service.get(projectId, mediaId, user.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TranscriptService.TranscriptResponse start(@PathVariable UUID projectId, @PathVariable UUID mediaId,
                                                      @RequestBody(required = false) StartRequest req, @AuthenticationPrincipal AuthUser user) {
        return service.start(projectId, mediaId, user.id(), req == null ? null : req.language());
    }

    @PatchMapping("/segments/{segmentId}")
    public TranscriptService.TranscriptResponse edit(@PathVariable UUID projectId, @PathVariable UUID mediaId, @PathVariable String segmentId,
                                                     @RequestBody EditRequest req, @AuthenticationPrincipal AuthUser user) {
        return service.editSegment(projectId, mediaId, user.id(), segmentId, req.text());
    }
}
