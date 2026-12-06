package com.copilot.video.timeline;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TimelineClipRepository extends JpaRepository<TimelineClip, UUID> {
    List<TimelineClip> findByTrack_Project_IdOrderByStartMsAsc(UUID projectId);
    Optional<TimelineClip> findByIdAndTrack_Project_Id(UUID id, UUID projectId);
    long countByTrack_Project_Id(UUID projectId);
    boolean existsByVideo_IdAndTrack_LockedTrue(UUID videoId);

    @Query("select coalesce(max(c.startMs + c.durationMs), 0) from TimelineClip c where c.track.id = :trackId")
    long findTrackEndMs(@Param("trackId") UUID trackId);
}
