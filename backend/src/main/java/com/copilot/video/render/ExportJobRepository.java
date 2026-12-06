package com.copilot.video.render;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExportJobRepository extends JpaRepository<ExportJob, UUID> {
    List<ExportJob> findTop10ByProject_IdOrderByCreatedAtDesc(UUID projectId);
    Optional<ExportJob> findByIdAndProject_Id(UUID id, UUID projectId);
    boolean existsByProject_IdAndStatusIn(UUID projectId, List<ExportJob.Status> statuses);
}
