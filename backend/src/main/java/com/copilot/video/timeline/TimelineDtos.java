package com.copilot.video.timeline;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.util.List;
import java.util.UUID;

public final class TimelineDtos {
    private TimelineDtos() {}

    public record ClipResponse(UUID id, UUID trackId, UUID videoId, String videoName, long startMs,
                               long durationMs, long sourceInMs, String effectType, Double opacity) {}

    public record TrackResponse(UUID id, String name, TrackType type, int position, boolean muted, boolean locked,
                                List<ClipResponse> clips) {}

    public record TimelineResponse(UUID projectId, long durationMs, List<TrackResponse> tracks) {}

    public record AddClipRequest(@NotNull UUID trackId, @NotNull UUID videoId, @PositiveOrZero Long startMs) {}

    public record UpdateClipRequest(UUID trackId, @PositiveOrZero Long startMs, Long durationMs, @PositiveOrZero Long sourceInMs) {}

    public record UpdateTrackRequest(Boolean muted, Boolean locked) {}
}
