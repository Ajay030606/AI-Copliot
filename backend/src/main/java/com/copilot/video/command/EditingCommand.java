package com.copilot.video.command;

import com.copilot.video.common.BaseEntity;
import com.copilot.video.project.Project;
import com.copilot.video.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "editing_commands")
public class EditingCommand extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", nullable = false)
    private Project project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "command_text", nullable = false)
    private String commandText;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CommandStatus status;

    @Column(name = "status_message")
    private String statusMessage;

    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String interpretation;

    /** Validated, id-resolved operations awaiting approval (and, once applied, the clips/effects they touched). */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String proposal;

    /** Which interpreter produced the proposal: model id, or "rules" for the rule-based fallback. */
    private String engine;
}
