package com.copilot.video.render;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExportJobRepository extends JpaRepository<ExportJob, UUID> {
    List<ExportJob> findTop10ByProject_IdOrderByCreatedAtDesc(UUID projectId);
    List<ExportJob> findByProject_IdOrderByCreatedAtDesc(UUID projectId);
    Optional<ExportJob> findByIdAndProject_Id(UUID id, UUID projectId);
    @Transactional
    @Modifying
    @Query("update ExportJob j set j.status = com.copilot.video.render.ExportJob.Status.FAILED, j.error = 'Interrupted by server restart' "
            + "where j.status in (com.copilot.video.render.ExportJob.Status.QUEUED, com.copilot.video.render.ExportJob.Status.RUNNING)")
    int failInterrupted();

    boolean existsByProject_IdAndStatusIn(UUID projectId, List<ExportJob.Status> statuses);
}
