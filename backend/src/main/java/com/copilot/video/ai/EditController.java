package com.copilot.video.ai;

import com.copilot.video.project.ProjectService;
import com.copilot.video.security.AuthUser;
import com.copilot.video.timeline.TimelineDtos.TimelineResponse;
import com.copilot.video.timeline.TimelineService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Manual (non-AI) edits from the effects library / inspector, using the same validated operation DTOs as the AI. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class EditController {
    private final EditEngine engine;
    private final ProjectService projects;
    private final TimelineService timeline;
    private final LlmClient llm;

    public record EditRequest(@NotEmpty @Size(max = 20) List<@Valid EditOperation> operations, @Size(max = 120) String label) {}

    public record EditResponse(List<String> messages, List<UUID> clipTargets, List<UUID> effectTargets, TimelineResponse timeline) {}

    @PostMapping("/projects/{projectId}/edits")
    public EditResponse apply(@PathVariable UUID projectId, @Valid @RequestBody EditRequest req, @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        String label = req.label() != null && !req.label().isBlank() ? req.label() : "Edit: " + req.operations().get(0).operation().name().toLowerCase().replace('_', ' ');
        EditEngine.Result r = engine.apply(projectId, req.operations(), label);
        return new EditResponse(r.messages(), r.clipTargets(), r.effectTargets(), timeline.getTimeline(projectId, user.id()));
    }

    @GetMapping("/ai/models")
    public Map<String, Object> models() {
        List<Map<String, String>> list = new ArrayList<>();
        if (llm.isConfigured()) {
            list.add(Map.of("id", "claude-opus-5-5", "label", "Claude Opus 5.5", "note", "best reasoning"));
            list.add(Map.of("id", "claude-sonnet-5-5", "label", "Claude Sonnet 5.5", "note", "balanced"));
            list.add(Map.of("id", "gpt-6-luna", "label", "GPT 6 Luna", "note", "fastest"));
        }
        list.add(Map.of("id", CommandInterpreter.RULES, "label", "Rules only", "note", "rule-based fallback, no AI"));
        return Map.of("default", llm.isConfigured() ? llm.model() : CommandInterpreter.RULES, "models", list);
    }
}
