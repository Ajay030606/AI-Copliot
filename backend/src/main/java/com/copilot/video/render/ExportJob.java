package com.copilot.video.render;

import com.copilot.video.common.BaseEntity;
import com.copilot.video.project.Project;
import com.copilot.video.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "export_jobs")
public class ExportJob extends BaseEntity {
    public enum Status { QUEUED, RUNNING, COMPLETED, FAILED }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", nullable = false)
    private Project project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.QUEUED;

    @Column(nullable = false)
    private double progress;

    @Column(name = "duration_ms", nullable = false)
    private long durationMs;

    @Column(name = "output_key")
    private String outputKey;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    private String error;
}
