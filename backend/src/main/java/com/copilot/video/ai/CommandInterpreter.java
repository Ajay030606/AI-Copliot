package com.copilot.video.ai;

import com.copilot.video.command.CommandStatus;
import com.copilot.video.common.ApiException;
import com.copilot.video.timeline.EffectNames;
import com.copilot.video.timeline.TimelineDtos.ClipResponse;
import com.copilot.video.timeline.TimelineDtos.TimelineResponse;
import com.copilot.video.timeline.TimelineService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Uses the LLM to translate a natural-language command into timeline actions, then applies them. */
@Service
@RequiredArgsConstructor
public class CommandInterpreter {
    private static final long MAX_EFFECT_MS = 10 * 60 * 1000;

    private static final String SYSTEM = """
            You translate natural-language video editing instructions into JSON actions for a multi-track timeline editor.
            Only these actions exist:
              {"type":"add_fire_overlay","startSec":number,"endSec":number,"opacity":number 0-1 (default 0.85)}
              {"type":"set_fire_opacity","opacity":number 0-1}
            Rules:
            - Parse times like "10 to 15 seconds", "0:10-0:15", "from 1:02 for 3 seconds". Seconds may be decimals.
            - If no time is given for a fire overlay, use startSec 0 and endSec = min(5, timeline duration) (or 5 if the timeline is empty).
            - For relative opacity changes ("reduce", "lower", "make it subtle", "increase") compute the new absolute value from the current fire opacity in the context (reduce ≈ current × 0.6, increase ≈ min(1, current × 1.4)).
            - set_fire_opacity only makes sense if fire overlays exist; otherwise return no actions and explain in "unsupported".
            - Anything else (other overlays, transitions, colour grades, text, cuts, speed, audio...) is not built yet: return no actions and a short reason in "unsupported".
            Respond with JSON only: {"actions":[...], "reply":"one short sentence describing the edit", "unsupported":null or "reason"}
            """;

    private final LlmClient llm;
    private final TimelineService timeline;
    private final ObjectMapper mapper;

    public record Outcome(CommandStatus status, String message, String interpretation) {}

    public Outcome interpret(UUID projectId, UUID userId, String text) {
        TimelineResponse tl = timeline.getTimeline(projectId, userId);
        JsonNode result;
        try {
            result = llm.completeJson(SYSTEM, context(tl, text));
        } catch (LlmClient.LlmException e) {
            return new Outcome(CommandStatus.FAILED, e.getMessage(), null);
        }
        String interpretation = result.toString();
        List<String> done = new ArrayList<>();
        try {
            for (JsonNode a : result.path("actions")) {
                done.add(apply(projectId, a, text));
            }
        } catch (ApiException e) {
            String prefix = done.isEmpty() ? "" : String.join("; ", done) + ". Then failed: ";
            return new Outcome(CommandStatus.FAILED, prefix + e.getMessage(), interpretation);
        }
        if (done.isEmpty()) {
            String reason = result.path("unsupported").asText("");
            return new Outcome(CommandStatus.UNSUPPORTED,
                    reason.isBlank() || "null".equals(reason) ? "The AI could not map this to a supported edit." : reason, interpretation);
        }
        return new Outcome(CommandStatus.APPLIED, String.join("; ", done) + ".", interpretation);
    }

    private String apply(UUID projectId, JsonNode a, String text) {
        String label = "AI: " + (text.length() > 60 ? text.substring(0, 60) + "…" : text);
        switch (a.path("type").asText()) {
            case "add_fire_overlay" -> {
                long start = Math.round(a.path("startSec").asDouble(-1) * 1000);
                long end = Math.round(a.path("endSec").asDouble(-1) * 1000);
                double opacity = a.path("opacity").asDouble(0.85);
                if (start < 0 || end <= start) throw ApiException.badRequest("Invalid time range for the fire overlay");
                if (end - start > MAX_EFFECT_MS) throw ApiException.badRequest("Fire overlay is limited to 10 minutes");
                ClipResponse c = timeline.addEffectClip(projectId, EffectNames.FIRE, start, end - start, opacity, label);
                return String.format("Added Fire Overlay on V2 from %s to %s at %d%% opacity",
                        secs(c.startMs()), secs(c.startMs() + c.durationMs()), Math.round(opacity * 100));
            }
            case "set_fire_opacity" -> {
                double opacity = Math.max(0, Math.min(1, a.path("opacity").asDouble(-1)));
                int n = timeline.setEffectOpacity(projectId, EffectNames.FIRE, opacity, label);
                if (n == 0) throw ApiException.badRequest("There is no fire overlay on the timeline yet");
                return String.format("Set opacity of %d fire overlay%s to %d%%", n, n == 1 ? "" : "s", Math.round(opacity * 100));
            }
            default -> throw ApiException.badRequest("Unknown action from AI: " + a.path("type").asText());
        }
    }

    private String context(TimelineResponse tl, String text) {
        List<Map<String, Object>> fires = new ArrayList<>();
        tl.tracks().forEach(t -> t.clips().stream().filter(c -> EffectNames.FIRE.equals(c.effectType())).forEach(c -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("startSec", c.startMs() / 1000.0);
            m.put("endSec", (c.startMs() + c.durationMs()) / 1000.0);
            m.put("opacity", c.opacity());
            fires.add(m);
        }));
        try {
            return mapper.writeValueAsString(Map.of(
                    "timelineDurationSec", tl.durationMs() / 1000.0,
                    "fireOverlays", fires,
                    "instruction", text));
        } catch (Exception e) {
            return text;
        }
    }

    private static String secs(long ms) {
        return String.format("%.1fs", ms / 1000.0);
    }
}
