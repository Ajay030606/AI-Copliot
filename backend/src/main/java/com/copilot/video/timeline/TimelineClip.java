package com.copilot.video.timeline;

import com.copilot.video.common.BaseEntity;
import com.copilot.video.media.Video;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "timeline_clips")
public class TimelineClip extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "track_id", nullable = false)
    private TimelineTrack track;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "video_id")
    private Video video;

    @Column(name = "start_ms", nullable = false)
    private long startMs;

    @Column(name = "duration_ms", nullable = false)
    private long durationMs;

    @Column(name = "source_in_ms", nullable = false)
    private long sourceInMs;

    /** Playback rate: timeline duration = source span / speed. */
    @Column(nullable = false)
    private double speed = 1.0;

    @Column(nullable = false)
    private boolean reversed;

    /** Audio gain (0 = silent, 1 = original, up to 2). */
    @Column(nullable = false)
    private double volume = 1.0;

    /** Length of source media consumed by this clip. */
    public long sourceSpanMs() {
        return Math.round(durationMs * speed);
    }
}
