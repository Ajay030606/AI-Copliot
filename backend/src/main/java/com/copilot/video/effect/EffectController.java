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

    /** Effects library: every entry can be added from the Effects panel or through an AI command. */
    private static final List<EffectDefinition> CATALOG = List.of(
            new EffectDefinition("fire", "Fire Overlay", "Overlays", "Generated fire layer, screen blend · opacity, position", true),
            new EffectDefinition("smoke", "Smoke Overlay", "Overlays", "Drifting smoke layer, screen blend · opacity, position", true),
            new EffectDefinition("glitch", "Glitch", "Filters", "RGB jitter / displacement · intensity", true),
            new EffectDefinition("glow", "Glow", "Filters", "Soft bloom on highlights · intensity", true),
            new EffectDefinition("blur", "Blur", "Filters", "Gaussian blur · intensity", true),
            new EffectDefinition("bw", "Black & White", "Filters", "Monochrome conversion", true),
            new EffectDefinition("fade_in", "Fade In", "Transitions", "Fade from black at the clip start", true),
            new EffectDefinition("fade_out", "Fade Out", "Transitions", "Fade to black at the clip end", true),
            new EffectDefinition("cross_dissolve", "Cross Dissolve", "Transitions", "Blend between two touching clips", true),
            new EffectDefinition("glitch_transition", "Glitch Transition", "Transitions", "Glitch burst across a cut", true),
            new EffectDefinition("text", "Title", "Text", "Text overlay on T1 · content, colour, size, position", true));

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
