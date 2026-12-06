package com.copilot.video.media;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VideoRepository extends JpaRepository<Video, UUID> {
    List<Video> findByProject_IdOrderByCreatedAtDesc(UUID projectId);
    Optional<Video> findByIdAndProject_Id(UUID id, UUID projectId);
    long countByProject_Id(UUID projectId);
}
