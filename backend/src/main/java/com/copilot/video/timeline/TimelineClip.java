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
}
