package com.copilot.video.version;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ProjectVersionRepository extends JpaRepository<ProjectVersion, UUID> {
    List<ProjectVersion> findByProject_IdOrderByVersionNumberDesc(UUID projectId);

    @Query("select coalesce(max(v.versionNumber), 0) from ProjectVersion v where v.project.id = :projectId")
    int findLatestNumber(@Param("projectId") UUID projectId);
}
