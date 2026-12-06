package com.copilot.video.transcript;

import com.copilot.video.common.BaseEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "transcripts")
public class Transcript extends BaseEntity {
    @Column(name = "video_id", nullable = false, unique = true)
    private UUID videoId;

    /** PROCESSING | READY | FAILED */
    @Column(nullable = false)
    private String status;

    @Column(name = "requested_language")
    private String requestedLanguage;

    @Column(name = "detected_language")
    private String detectedLanguage;

    /** JSON array of {id, start, end, text, originalText} (seconds). */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String segments;

    private String error;

    private String model;
}
