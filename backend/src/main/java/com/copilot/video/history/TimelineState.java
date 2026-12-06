package com.copilot.video.history;

import java.util.List;
import java.util.UUID;

/** Full, restorable state of a project's timeline (clips, their effects, track flags). */
public record TimelineState(List<TrackState> tracks, List<ClipState> clips) {
    public record TrackState(UUID id, boolean muted, boolean locked) {}

    public record ClipState(UUID id, UUID trackId, UUID videoId, long startMs, long durationMs, long sourceInMs,
                            List<EffectState> effects) {}

    public record EffectState(UUID id, String type, String parameters, long startMs, Long endMs) {}
}
