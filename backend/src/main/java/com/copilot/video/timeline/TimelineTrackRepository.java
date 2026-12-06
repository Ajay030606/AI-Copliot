package com.copilot.video.timeline;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TimelineTrackRepository extends JpaRepository<TimelineTrack, UUID> {
    List<TimelineTrack> findByProject_IdOrderByPositionAsc(UUID projectId);
    Optional<TimelineTrack> findByIdAndProject_Id(UUID id, UUID projectId);
}
