package com.copilot.video.timeline;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.util.List;
import java.util.UUID;

public final class TimelineDtos {
    private TimelineDtos() {}

    public record ClipResponse(UUID id, UUID projectId, UUID trackId, UUID videoId, String videoName, long startMs,
                               long durationMs, long sourceInMs, long sourceOutMs, int layer, String effectType, Double opacity,
                               double speed, boolean reversed, double volume, List<EffectView> effects) {}

    /** An effect attached to a clip (filters, transitions, audio fades) or carried by a media-less clip (overlay, text). */
    public record EffectView(UUID id, String type, String kind, String label, com.fasterxml.jackson.databind.JsonNode params,
                             long startMs, Long endMs) {}

    public record TrackResponse(UUID id, String name, String label, TrackType type, int position, boolean muted, boolean locked,
                                List<ClipResponse> clips) {}

    public record TimelineResponse(UUID projectId, long durationMs, List<TrackResponse> tracks) {}

    public record AddClipRequest(@NotNull UUID trackId, @NotNull UUID videoId, @PositiveOrZero Long startMs) {}

    public record UpdateClipRequest(UUID trackId, @PositiveOrZero Long startMs, Long durationMs, @PositiveOrZero Long sourceInMs) {}

    public record SplitRequest(@NotNull @PositiveOrZero Long atMs) {}

    public record ClipState(UUID id, @NotNull UUID trackId, UUID videoId, @NotNull @PositiveOrZero Long startMs,
                            @NotNull Long durationMs, @NotNull @PositiveOrZero Long sourceInMs) {}

    public record SaveTimelineRequest(@NotNull List<@jakarta.validation.Valid ClipState> clips) {}

    public record UpdateTrackRequest(Boolean muted, Boolean locked) {}
}
