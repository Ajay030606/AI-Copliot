package com.copilot.video.project;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProjectRepository extends JpaRepository<Project, UUID> {
    List<Project> findByOwner_IdOrderByUpdatedAtDesc(UUID ownerId);
    Optional<Project> findByIdAndOwner_Id(UUID id, UUID ownerId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Project p where p.id = :id")
    void deleteDirect(@Param("id") UUID id);
}
