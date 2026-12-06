package com.copilot.video.history;

import java.util.List;
import java.util.UUID;

/** Full, restorable state of a project's timeline (clips, their effects, track flags). */
public record TimelineState(List<TrackState> tracks, List<ClipState> clips) {
    public record TrackState(UUID id, boolean muted, boolean locked) {}

    public record ClipState(UUID id, UUID trackId, UUID videoId, long startMs, long durationMs, long sourceInMs,
                            List<EffectState> effects, Double speed, Boolean reversed, Double volume) {
        public double speedOr1() { return speed == null ? 1.0 : speed; }
        public boolean reversedOrFalse() { return reversed != null && reversed; }
        public double volumeOr1() { return volume == null ? 1.0 : volume; }
    }

    public record EffectState(UUID id, String type, String parameters, long startMs, Long endMs) {}
}
