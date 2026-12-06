package com.copilot.video.ai;

import com.copilot.video.command.CommandStatus;
import com.copilot.video.common.ApiException;
import com.copilot.video.timeline.TimelineService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/** Uses the LLM to translate a natural-language command into timeline operations, then applies them atomically. */
@Service
@RequiredArgsConstructor
public class CommandInterpreter {
    private static final String SYSTEM = """
            You are the command engine of a multi-track video editor. Convert the user's instruction into a JSON list of
            timeline operations using ONLY the ids given in the context (media "m#", clips "c#", tracks by name like "V1").
            Times are in seconds on the timeline. Operations run in order, all-or-nothing.

            Operations:
              {"type":"merge_media","media":["m1","m2"] (optional; omit = all videos in upload order),"track":"V1" (optional),"startSec":0 (optional)}
                 -> replaces the track's clips with the videos placed back-to-back. Use for "merge/join/combine/stitch the videos".
              {"type":"append_media","media":"m1","track":"V1" (optional),"startSec":n (optional; omit = end of track)}
              {"type":"remove_clip","clip":"c1"}
              {"type":"move_clip","clip":"c1","startSec":n,"track":"V2" (optional)}
              {"type":"trim_clip","clip":"c1","newStartSec":n (optional),"newEndSec":n (optional)}   (timeline in/out points of the clip)
              {"type":"split_clip","atSec":n,"clip":"c1" (optional; omit = every clip under that time)}
              {"type":"delete_range","startSec":n,"endSec":n,"ripple":true}   (cut a time span from all unlocked tracks; ripple closes the gap)
              {"type":"close_gaps","track":"V1" (optional; omit = all video/audio tracks)}
              {"type":"reorder_clips","clips":["c2","c1"]}   (same track; laid back-to-back in this order)
              {"type":"duplicate_clip","clip":"c1","startSec":n (optional)}
              {"type":"set_track","track":"A1","muted":true|false (optional),"locked":true|false (optional)}   (muted = hidden for video tracks)
              {"type":"add_fire_overlay","startSec":n,"endSec":n,"opacity":0-1 (default 0.85)}
              {"type":"set_fire_opacity","opacity":0-1}   (relative: reduce ≈ current×0.6, increase ≈ min(1,current×1.4))
              {"type":"remove_fire_overlays"}

            Guidance:
            - "first/second/last video" means media upload order unless the user clearly means timeline order of clips on V1.
            - "cut/remove the first 3 seconds" -> delete_range 0..3. "keep only 2s to 8s of c1" -> trim_clip.
            - "put the second clip first" / "swap" -> reorder_clips. "remove gaps" -> close_gaps.
            - Clips on the same track must not overlap after the edit; plan moves accordingly.
            - Never invent ids. If the request needs media that is not in the library, or is ambiguous, return no actions and put a short
              question or reason in "unsupported".
            - Not built yet (return no actions + reason): transitions other than cuts, colour grading, text/titles, speed changes,
              audio volume/fades, crop/zoom/transform, effects other than fire, and exporting (tell the user to press Export).
            Respond with JSON only: {"actions":[...], "reply":"one short sentence describing the edit", "unsupported":null or "reason"}
            """;

    private final LlmClient llm;
    private final CommandEditor editor;
    private final ObjectMapper mapper;

    public record Outcome(CommandStatus status, String message, String interpretation) {}

    public Outcome interpret(UUID projectId, UUID userId, String text) {
        CommandEditor.Description desc = editor.describe(projectId);
        JsonNode result;
        try {
            result = llm.completeJson(SYSTEM, mapper.writeValueAsString(java.util.Map.of("context", desc.context(), "instruction", text)));
        } catch (LlmClient.LlmException e) {
            return new Outcome(CommandStatus.FAILED, e.getMessage(), null);
        } catch (Exception e) {
            return new Outcome(CommandStatus.FAILED, "Could not prepare the AI request", null);
        }
        String interpretation = result.toString();
        JsonNode actions = result.path("actions");
        if (!actions.isArray() || actions.isEmpty()) {
            String reason = result.path("unsupported").asText("");
            return new Outcome(CommandStatus.UNSUPPORTED,
                    reason.isBlank() || "null".equals(reason) ? "The AI could not map this to a supported edit." : reason, interpretation);
        }
        String label = "AI: " + (text.length() > 60 ? text.substring(0, 60) + "…" : text);
        try {
            List<String> done = editor.apply(projectId, actions, desc.aliases(), label);
            return new Outcome(CommandStatus.APPLIED, String.join("; ", done) + ".", interpretation);
        } catch (ApiException e) {
            return new Outcome(CommandStatus.FAILED, e.getMessage() + " — no changes were made.", interpretation);
        }
    }
}
