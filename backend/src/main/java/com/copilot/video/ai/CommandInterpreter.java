package com.copilot.video.ai;

import com.copilot.video.command.CommandStatus;
import com.copilot.video.common.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Workflow: user command -> AI interpretation (or rule-based fallback) -> structured operations -> alias resolution +
 * validation (dry run) -> proposed edit. The edit only reaches the timeline when the user approves it ({@link #approve}).
 * The AI output is treated purely as data: it is parsed into {@link EditOperation} DTOs and never executed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CommandInterpreter {
    public static final String RULES = "rules";

    private static final String SYSTEM = """
            You are the command interpreter of a non-destructive multi-track video editor. Translate the user's instruction into
            structured editing operations. You never run code; you only return JSON data.

            The context lists tracks (T1 text, V3 effects/overlays, V2/V1 video, A1 original audio, A2 background music, A3 sfx),
            media files ("m#"), timeline clips ("c#", with timeline start/end and source in/out in seconds) and effects ("e#").
            "selectedClip" is the clip the user has selected; "this clip", "it", "the selected clip" refer to it. Follow-ups such as
            "make it faster" or "change its opacity" refer to previousCommandTargets when nothing else fits. Only use ids present in
            the context, or the literal "selected". Times are in seconds.

            Each operation is an object whose "operation" field names it, e.g.
              {"operation":"TRIM_CLIP","clip_id":"c1","source_start":5,"source_end":20}
            Operations (snake_case fields; omit unused fields):
              TRIM_START {clip_id, seconds}                     remove N seconds from the beginning of a clip
              TRIM_END {clip_id, seconds}                       remove N seconds from the end of a clip
              TRIM_CLIP {clip_id, source_start, source_end}     keep only that part of the clip's source media ("trim this clip from 5 to 20 seconds")
              SPLIT_CLIP {clip_id?, at_sec}                     timeline time; omit clip_id to split every clip under that time
              MERGE_CLIPS {clip_ids:[..]}                       adjacent pieces of the same source on one track become one clip
              DELETE_CLIP {clip_id}                             also used to remove an audio clip
              DUPLICATE_CLIP {clip_id, start_sec?}
              MOVE_CLIP {clip_id, start_sec, track?}
              SET_SPEED {clip_id, speed}                        0.25-4 (2 = twice as fast, 0.5 = half speed)
              REVERSE_CLIP {clip_id, reversed}
              ADD_EFFECT {effect, clip_id? | start_sec+end_sec, opacity?, intensity?, position?}
                  effect: fire | smoke (overlays on V3, need a time range or a clip whose range they cover)
                          glitch | glow | blur | bw (black-and-white). With clip_id they apply to that clip; with a range they
                          become a timed adjustment layer on V3. opacity/intensity 0-1. position: full, center, top, bottom,
                          left, right, top-left, top-right, bottom-left, bottom-right.
              UPDATE_EFFECT {effect_id | effect (+clip_id?), opacity?, intensity?, position?, start_sec?, end_sec?}
              REMOVE_EFFECT {effect_id | effect (+clip_id?)}    effect may also be: color, fade_in, fade_out, cross_dissolve, audio_fade_in, audio_fade_out
              ADJUST_COLOR {clip_id, brightness?, contrast?, saturation?}   multipliers: 1 = unchanged, 1.2 = +20%, 0.7 = -30%
              ADD_TRANSITION {transition, clip_id? | from_clip_id+to_clip_id, duration_sec?}
                  transition: fade_in | fade_out (one clip) | cross_dissolve | glitch (between two touching clips; clip_id = either clip)
              ADD_TEXT {text, start_sec?, duration_sec?, color?, font_size?, position?}   position: top, center, bottom, lower-third; "at the beginning" = 0
              UPDATE_TEXT {clip_id?, text?, color?, font_size?, position?, duration_sec?, start_sec?}
              ADD_AUDIO {media_id, track? (default A2), start_sec?, volume?}
              SET_VOLUME {clip_id | track, volume}              0-2 (0.3 = 30%). Background music = track "A2"
              MUTE_ORIGINAL_AUDIO {muted}
              AUDIO_FADE {clip_id | track, direction: in|out, duration_sec?}   "fade out the music at the end" = track A2, out

            Rules:
            - Percentages become fractions (40% -> 0.4). Keep values the user did not mention unchanged.
            - If the instruction is ambiguous (unclear which clip, missing time, several matches) return status "clarify" with a short
              question instead of guessing. If the instruction needs a clip and selectedClip is null and the context does not
              identify one, ask.
            - If it asks for something these operations cannot do (export/rendering, masking, tracking, AI-generated effects,
              keyframes, colour grading presets, etc.) return status "unsupported" with a one-sentence reason.
            Respond with JSON only:
            {"status":"ok"|"clarify"|"unsupported","operations":[...],"summary":"one short sentence describing the edit","question":null or "..."}
            """;

    private final LlmClient llm;
    private final RuleBasedParser rules;
    private final EditEngine engine;
    private final ObjectMapper mapper;

    public record Outcome(CommandStatus status, String message, String engine, String interpretation, String proposal) {}

    public Outcome propose(UUID projectId, String text, UUID selectedClipId, String model, List<UUID> lastClips, List<UUID> lastEffects) {
        EditEngine.Description desc = engine.describe(projectId, selectedClipId, lastClips, lastEffects);
        boolean useRules = RULES.equals(model) || !llm.isConfigured();
        String engineName;
        JsonNode result;
        if (useRules) {
            engineName = RULES;
            result = rules.parse(text, desc);
        } else {
            String m = model != null && LlmClient.MODELS.contains(model) ? model : llm.model();
            try {
                result = llm.completeJson(SYSTEM, mapper.writeValueAsString(Map.of("context", desc.context(), "instruction", text)), m);
                engineName = m;
            } catch (Exception e) {
                log.warn("AI interpretation failed, using rule-based fallback: {}", e.getMessage());
                engineName = RULES + " (AI unavailable: " + e.getMessage() + ")";
                result = rules.parse(text, desc);
            }
        }
        String interpretation = result.toString();
        String status = result.path("status").asText("ok");
        String summary = textOrNull(result, "summary");
        if ("clarify".equals(status)) {
            return new Outcome(CommandStatus.NEEDS_CLARIFICATION, Optional.ofNullable(textOrNull(result, "question")).orElse("Could you be more specific?"), engineName, interpretation, null);
        }
        List<EditOperation> ops;
        try {
            ops = mapper.convertValue(result.path("operations"), new TypeReference<List<EditOperation>>() {});
        } catch (IllegalArgumentException e) {
            return new Outcome(CommandStatus.FAILED, "The interpreter returned an operation this editor does not support.", engineName, interpretation, null);
        }
        if ("unsupported".equals(status) || ops == null || ops.isEmpty()) {
            return new Outcome(CommandStatus.UNSUPPORTED, summary != null ? summary : "This request does not map to a supported edit.", engineName, interpretation, null);
        }
        try {
            List<EditOperation> resolved = ops.stream().map(o -> resolve(o, desc, selectedClipId)).toList();
            EditEngine.Result preview = engine.dryRun(projectId, resolved);
            ObjectNode proposal = mapper.createObjectNode();
            proposal.set("operations", mapper.valueToTree(resolved));
            proposal.set("descriptions", mapper.valueToTree(preview.messages()));
            proposal.put("summary", summary);
            return new Outcome(CommandStatus.PROPOSED, summary != null ? summary : String.join("; ", preview.messages()), engineName, interpretation, proposal.toString());
        } catch (ClarifyException e) {
            return new Outcome(CommandStatus.NEEDS_CLARIFICATION, e.getMessage(), engineName, interpretation, null);
        } catch (ApiException e) {
            return new Outcome(CommandStatus.FAILED, "Can't apply this edit: " + e.getMessage(), engineName, interpretation, null);
        }
    }

    /** Re-validates and applies a stored proposal as one undoable step; returns the updated proposal (with real targets). */
    public ObjectNode approve(UUID projectId, String proposalJson, String label) {
        try {
            ObjectNode proposal = (ObjectNode) mapper.readTree(proposalJson);
            List<EditOperation> ops = mapper.convertValue(proposal.path("operations"), new TypeReference<List<EditOperation>>() {});
            EditEngine.Result r = engine.apply(projectId, ops, label);
            proposal.set("descriptions", mapper.valueToTree(r.messages()));
            proposal.set("targets", mapper.valueToTree(Map.of("clips", r.clipTargets(), "effects", r.effectTargets())));
            return proposal;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("Stored proposal is unreadable");
        }
    }

    private EditOperation resolve(EditOperation o, EditEngine.Description d, UUID selected) {
        return o.mapIds(id -> ref(id, d.aliases().clips(), "selected".equalsIgnoreCase(id) ? selected : null, "clip"),
                id -> ref(id, d.aliases().media(), null, "media"),
                id -> ref(id, d.aliases().effects(), null, "effect"));
    }

    private static String ref(String id, Map<String, UUID> aliases, UUID selected, String what) {
        if ("selected".equalsIgnoreCase(id)) {
            if (selected == null) throw new ClarifyException("Which clip? Select a clip on the timeline first, then repeat the command.");
            return selected.toString();
        }
        UUID u = aliases.get(id.trim());
        if (u != null) return u.toString();
        if (aliases.containsValue(parseUuid(id))) return id;
        throw ApiException.badRequest("the interpreter referred to an unknown " + what + " (" + id + ")");
    }

    private static UUID parseUuid(String s) {
        try {
            return UUID.fromString(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String textOrNull(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isTextual() && !v.asText().isBlank() && !"null".equals(v.asText()) ? v.asText() : null;
    }
}
