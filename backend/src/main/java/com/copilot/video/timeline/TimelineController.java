package com.copilot.video.timeline;

import com.copilot.video.security.AuthUser;
import com.copilot.video.timeline.TimelineDtos.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/projects/{projectId}/timeline")
@RequiredArgsConstructor
public class TimelineController {
    private final TimelineService service;

    @GetMapping
    public TimelineResponse get(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        return service.getTimeline(projectId, user.id());
    }

    @PostMapping("/clips")
    @ResponseStatus(HttpStatus.CREATED)
    public ClipResponse addClip(@PathVariable UUID projectId, @Valid @RequestBody AddClipRequest req,
                                @AuthenticationPrincipal AuthUser user) {
        return service.addClip(projectId, user.id(), req);
    }

    @PatchMapping("/clips/{clipId}")
    public ClipResponse updateClip(@PathVariable UUID projectId, @PathVariable UUID clipId,
                                   @Valid @RequestBody UpdateClipRequest req, @AuthenticationPrincipal AuthUser user) {
        return service.updateClip(projectId, clipId, user.id(), req);
    }

    @PostMapping("/clips/{clipId}/split")
    public List<ClipResponse> split(@PathVariable UUID projectId, @PathVariable UUID clipId,
                                    @Valid @RequestBody SplitRequest req, @AuthenticationPrincipal AuthUser user) {
        return service.splitClip(projectId, clipId, user.id(), req.atMs());
    }

    @PutMapping
    public TimelineResponse save(@PathVariable UUID projectId, @Valid @RequestBody SaveTimelineRequest req,
                                 @AuthenticationPrincipal AuthUser user) {
        return service.saveState(projectId, user.id(), req);
    }

    @DeleteMapping("/clips/{clipId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteClip(@PathVariable UUID projectId, @PathVariable UUID clipId, @AuthenticationPrincipal AuthUser user) {
        service.deleteClip(projectId, clipId, user.id());
    }

    @PatchMapping("/tracks/{trackId}")
    public TrackResponse updateTrack(@PathVariable UUID projectId, @PathVariable UUID trackId,
                                     @RequestBody UpdateTrackRequest req, @AuthenticationPrincipal AuthUser user) {
        return service.updateTrack(projectId, trackId, user.id(), req);
    }
}
