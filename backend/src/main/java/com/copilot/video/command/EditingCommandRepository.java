package com.copilot.video.command;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface EditingCommandRepository extends JpaRepository<EditingCommand, UUID> {
    List<EditingCommand> findByProject_IdOrderByCreatedAtAsc(UUID projectId);
}
