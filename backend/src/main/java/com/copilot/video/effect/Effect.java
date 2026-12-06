package com.copilot.video.effect;

import com.copilot.video.common.BaseEntity;
import com.copilot.video.project.Project;
import com.copilot.video.timeline.TimelineClip;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Setter
@Entity
@Table(name = "effects")
public class Effect extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", nullable = false)
    private Project project;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "clip_id")
    private TimelineClip clip;

    @Column(name = "effect_type", nullable = false)
    private String effectType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String parameters = "{}";

    @Column(name = "start_ms", nullable = false)
    private long startMs;

    @Column(name = "end_ms")
    private Long endMs;
}
