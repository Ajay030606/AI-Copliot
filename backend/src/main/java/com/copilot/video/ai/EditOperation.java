package com.copilot.video.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * One structured, validated editing operation (snake_case JSON), e.g.
 * {"operation":"TRIM_CLIP","clip_id":"c1","source_start":5,"source_end":20}.
 * All times are seconds. Ids are aliases (c1, m1, e1, "selected") when produced by the AI and UUIDs once resolved.
 * The engine only ever maps these fields onto timeline rows; nothing in here is executed.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditOperation(
        @NotNull @com.fasterxml.jackson.annotation.JsonAlias({"type", "op"}) OperationType operation,
        @Size(max = 64) String clipId,
        @Size(max = 20) List<String> clipIds,
        @Size(max = 64) String fromClipId,
        @Size(max = 64) String toClipId,
        @Size(max = 64) String mediaId,
        @Size(max = 64) String effectId,
        @Size(max = 32) String effect,
        @Size(max = 32) String transition,
        @Size(max = 8) String track,
        Double seconds,
        Double sourceStart,
        Double sourceEnd,
        Double atSec,
        Double startSec,
        Double endSec,
        Double durationSec,
        Double speed,
        Boolean reversed,
        Double opacity,
        Double intensity,
        @Size(max = 24) String position,
        Double x,
        Double y,
        Double scale,
        Double brightness,
        Double contrast,
        Double saturation,
        @Size(max = 200) String text,
        @Size(max = 32) String color,
        Double fontSize,
        Double volume,
        Boolean muted,
        @Size(max = 8) String direction) {

    /** Copy with every id field passed through the given resolvers (alias -> UUID string). */
    public EditOperation mapIds(UnaryOperator<String> clip, UnaryOperator<String> media, UnaryOperator<String> fx) {
        return new EditOperation(operation, clipId == null ? null : clip.apply(clipId),
                clipIds == null ? null : clipIds.stream().map(clip).toList(),
                fromClipId == null ? null : clip.apply(fromClipId), toClipId == null ? null : clip.apply(toClipId),
                mediaId == null ? null : media.apply(mediaId), effectId == null ? null : fx.apply(effectId),
                effect, transition, track, seconds, sourceStart, sourceEnd, atSec, startSec, endSec, durationSec, speed, reversed,
                opacity, intensity, position, x, y, scale, brightness, contrast, saturation, text, color, fontSize, volume, muted, direction);
    }
}
