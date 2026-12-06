package com.copilot.video.effect;

import com.copilot.video.project.ProjectService;
import com.copilot.video.security.AuthUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class EffectController {
    private final EffectRepository effects;
    private final ProjectService projects;

    public record EffectDefinition(String type, String name, String category, String description, boolean available) {}

    public record EffectResponse(UUID id, UUID clipId, String type, String parameters, long startMs, Long endMs) {}

    /** Planned effects; none are renderable until the FFmpeg/effects engine is built. */
    private static final List<EffectDefinition> CATALOG = List.of(
            new EffectDefinition("overlay.fire", "Fire Overlay", "Overlays", "Generated fire layer (screen blend) — via AI Copilot", true),
            new EffectDefinition("overlay.smoke", "Smoke Overlay", "Overlays", "Drifting smoke layer", false),
            new EffectDefinition("overlay.light-leak", "Light Leak", "Overlays", "Film-style light leak", false),
            new EffectDefinition("transition.glitch", "Glitch", "Transitions", "Digital glitch between clips", false),
            new EffectDefinition("transition.crossfade", "Cross Dissolve", "Transitions", "Standard opacity crossfade", false),
            new EffectDefinition("transition.whip", "Whip Pan", "Transitions", "Motion-blurred whip transition", false),
            new EffectDefinition("color.cinematic", "Cinematic Grade", "Color", "Teal/orange film grade with letterbox", false),
            new EffectDefinition("color.mono", "Monochrome", "Color", "Black and white conversion", false),
            new EffectDefinition("text.glow", "Glowing Title", "Text", "Title text with soft bloom", false),
            new EffectDefinition("text.lower-third", "Lower Third", "Text", "Name and caption strap", false));

    @GetMapping("/effects/catalog")
    public List<EffectDefinition> catalog() {
        return CATALOG;
    }

    @GetMapping("/projects/{projectId}/effects")
    @Transactional(readOnly = true)
    public List<EffectResponse> list(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        return effects.findByProject_IdOrderByStartMsAsc(projectId).stream()
                .map(e -> new EffectResponse(e.getId(), e.getClip() != null ? e.getClip().getId() : null,
                        e.getEffectType(), e.getParameters(), e.getStartMs(), e.getEndMs()))
                .toList();
    }
}
