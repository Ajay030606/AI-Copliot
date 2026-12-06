package com.copilot.video.effect;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface EffectRepository extends JpaRepository<Effect, UUID> {
    List<Effect> findByProject_IdOrderByStartMsAsc(UUID projectId);
}
