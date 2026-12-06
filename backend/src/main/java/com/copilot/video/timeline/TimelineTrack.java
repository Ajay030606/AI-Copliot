package com.copilot.video.timeline;

import com.copilot.video.common.BaseEntity;
import com.copilot.video.project.Project;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "timeline_tracks")
public class TimelineTrack extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", nullable = false)
    private Project project;

    @Column(nullable = false)
    private String name;

    private String label;

    @Enumerated(EnumType.STRING)
    @Column(name = "track_type", nullable = false)
    private TrackType trackType;

    @Column(nullable = false)
    private int position;

    @Column(nullable = false)
    private boolean muted;

    @Column(nullable = false)
    private boolean locked;
}
