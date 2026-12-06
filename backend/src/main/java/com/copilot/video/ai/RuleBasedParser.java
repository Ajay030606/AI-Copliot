package com.copilot.video.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rule-based fallback interpreter (clearly labelled in the UI). Understands fixed phrasings of the supported commands and
 * produces the same structured JSON as the AI: {"status","operations","summary","question"}. Used when the AI is
 * unavailable or when the user picks "Rules only".
 */
@Component
@RequiredArgsConstructor
public class RuleBasedParser {
    private static final String NUM = "(\\d+(?:\\.\\d+)?)";
    private static final String UNIT = "\\s*(?:s|sec|secs|second|seconds)?";
    private static final Pattern RANGE = Pattern.compile("(?:from|between)\\s+" + NUM + UNIT + "\\s*(?:to|and|until|-|–)\\s*" + NUM);
    private static final Pattern PERCENT = Pattern.compile(NUM + "\\s*(?:%|percent)");
    private static final Pattern AT = Pattern.compile("\\bat\\s+" + NUM);
    private static final Pattern TO = Pattern.compile("\\bto\\s+" + NUM);
    private static final Pattern FIRST_N = Pattern.compile("(?:first|beginning|start)\\D{0,12}?" + NUM + "|" + NUM + UNIT + "\\s+(?:from|off|at)\\s+the\\s+(?:beginning|start)");
    private static final Pattern LAST_N = Pattern.compile("(?:last|end)\\D{0,12}?" + NUM + "|" + NUM + UNIT + "\\s+(?:from|off|at)\\s+the\\s+end");
    private static final Pattern EFFECT = Pattern.compile("\\b(fire|smoke|glitch|glow|blur)\\b");
    private static final Pattern TEXT_ADD = Pattern.compile("(?:add|put|insert|show)\\s+(?:a\\s+|the\\s+)?(?:title|text|caption|heading)\\s*(?:saying|that says|reading|:)?\\s*[\"“']?(.+?)[\"”']?(?:\\s+(?:at|from|in)\\s+the\\s+(beginning|start|end)|\\s+at\\s+" + NUM + UNIT + ")?\\s*\\.?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TEXT_CHANGE = Pattern.compile("change\\s+(?:the\\s+)?(?:text|title)\\s+to\\s+[\"“']?(.+?)[\"”']?\\s*\\.?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLOR = Pattern.compile("colou?r\\s+(?:to\\s+)?(#[0-9a-fA-F]{6}|[a-z]+)");

    private final ObjectMapper mapper;

    public ObjectNode parse(String raw, EditEngine.Description d) {
        String t = raw.toLowerCase(Locale.ROOT).trim();
        Ctx c = new Ctx(d, t);
        ObjectNode out = mapper.createObjectNode();
        ArrayNode ops = out.putArray("operations");
        ObjectNode op;
        try {
            op = rule(t, raw, c);
        } catch (ClarifyException e) {
            out.put("status", "clarify");
            out.put("question", e.getMessage());
            return out;
        } catch (RuntimeException e) {
            op = null;
        }
        if (op == null) {
            out.put("status", "unsupported");
            out.put("summary", "The rule-based engine did not recognise this phrasing. Try e.g. \"Trim this clip from 5 to 20 seconds\" or \"Add fire from 10 to 15 seconds\".");
            return out;
        }
        ops.add(op);
        out.put("status", "ok");
        out.put("summary", "Rule-based interpretation of: " + raw);
        return out;
    }

    private ObjectNode rule(String t, String raw, Ctx c) {
        Matcher m;
        if (t.matches(".*\\bmute\\b.*\\boriginal\\b.*") || t.matches(".*\\bmute\\b.*\\b(video|clip)('s)? (audio|sound)\\b.*")) return op("MUTE_ORIGINAL_AUDIO").put("muted", true);
        if (t.matches(".*\\bunmute\\b.*\\boriginal\\b.*")) return op("MUTE_ORIGINAL_AUDIO").put("muted", false);
        boolean music = t.matches(".*\\b(music|background|soundtrack|song)\\b.*");
        if (t.matches(".*\\badd\\b.*\\b(music|song|soundtrack)\\b.*")) {
            String media = c.lastAudioMedia();
            if (media == null) return null;
            ObjectNode o = op("ADD_AUDIO").put("media_id", media).put("track", "A2");
            if ((m = AT.matcher(t)).find()) o.put("start_sec", num(m.group(1)));
            return o;
        }
        if (t.contains("volume") && (m = PERCENT.matcher(t)).find()) {
            double v = num(m.group(1)) / 100.0;
            if (t.matches(".*\\b(reduce|lower|decrease)\\b.*\\bby\\b.*")) v = Math.max(0, 1 - v);
            ObjectNode o = op("SET_VOLUME").put("volume", v);
            return music ? o.put("track", "A2") : o.put("clip_id", c.clip());
        }
        if ((m = TEXT_CHANGE.matcher(raw.trim())).find()) return op("UPDATE_TEXT").put("text", m.group(1)).putPOJO("clip_id", c.textClip());
        if (t.matches(".*\\b(text|title)\\b.*") && (m = COLOR.matcher(t)).find()) return op("UPDATE_TEXT").put("color", m.group(1)).putPOJO("clip_id", c.textClip());
        if (t.matches(".*\\b(font|text) size\\b.*") && (m = Pattern.compile(NUM).matcher(t)).find()) return op("UPDATE_TEXT").put("font_size", num(m.group(1))).putPOJO("clip_id", c.textClip());
        if ((m = TEXT_ADD.matcher(raw.trim())).find() && !m.group(1).isBlank()) {
            ObjectNode o = op("ADD_TEXT").put("text", m.group(1).trim());
            if ("end".equalsIgnoreCase(m.group(2))) o.put("start_sec", Math.max(0, c.d.clips().stream().mapToLong(EditEngine.ClipInfo::endMs).max().orElse(3000) / 1000.0 - 3));
            else if (m.group(3) != null) o.put("start_sec", num(m.group(3)));
            else o.put("start_sec", 0);
            return o;
        }
        if (t.matches(".*\\bfade\\b.*")) {
            boolean out = t.matches(".*\\bfade[ -]?out\\b.*|.*\\bfade\\b.*\\bat the end\\b.*");
            if (music || t.matches(".*\\b(audio|sound)\\b.*")) {
                ObjectNode o = op("AUDIO_FADE").put("direction", out ? "out" : "in");
                return music ? o.put("track", "A2") : o.put("clip_id", c.clip());
            }
            if (t.matches(".*\\bbetween\\b.*") || t.matches(".*\\btransition\\b.*") && !t.matches(".*fade[ -]?(in|out).*")) return withClip(op("ADD_TRANSITION").put("transition", "cross_dissolve"), c.selectedOrNull());
            return op("ADD_TRANSITION").put("transition", out ? "fade_out" : "fade_in").put("clip_id", c.clip());
        }
        if (t.matches(".*\\bdissolve\\b.*")) return withClip(op("ADD_TRANSITION").put("transition", "cross_dissolve"), c.selectedOrNull());
        if (t.matches(".*\\bglitch\\b.*\\btransition\\b.*")) return withClip(op("ADD_TRANSITION").put("transition", "glitch"), c.selectedOrNull());
        m = EFFECT.matcher(t);
        String fx = m.find() ? m.group(1) : t.matches(".*\\b(black and white|black & white|b&w|grayscale|greyscale|monochrome)\\b.*") ? "bw" : null;
        if (t.contains("opacity") && (m = PERCENT.matcher(t)).find()) {
            ObjectNode o = op("UPDATE_EFFECT").put("opacity", num(m.group(1)) / 100.0);
            if (fx != null) return o.put("effect", fx);
            if (c.lastEffect() != null) return o.put("effect_id", c.lastEffect());
            return null;
        }
        if (fx != null && t.matches("^(remove|delete|take off|get rid of|clear)\\b.*")) return op("REMOVE_EFFECT").put("effect", fx);
        for (String k : List.of("brightness", "contrast", "saturation")) {
            if (t.contains(k) && (m = PERCENT.matcher(t)).find()) {
                double p = num(m.group(1)) / 100.0;
                double v = t.matches(".*\\b(decrease|reduce|lower|less|down)\\b.*") ? 1 - p : t.matches(".*\\b(increase|raise|more|up|boost)\\b.*") || t.contains(" by ") ? 1 + p : p;
                return op("ADJUST_COLOR").put(k, Math.max(0, v)).put("clip_id", c.clip());
            }
        }
        if (fx != null && t.matches("^(add|apply|put|make|give|turn).*")) {
            ObjectNode o = op("ADD_EFFECT").put("effect", fx);
            if ((m = RANGE.matcher(t)).find()) return o.put("start_sec", num(m.group(1))).put("end_sec", num(m.group(2)));
            if ((m = PERCENT.matcher(t)).find()) o.put("opacity", num(m.group(1)) / 100.0);
            return o.put("clip_id", c.clip());
        }
        if (t.matches(".*\\b(merge|join|combine)\\b.*")) {
            List<String> pair = t.contains("first two") ? c.firstTwo() : c.selectedAndNext();
            if (pair == null) return null;
            ObjectNode o = op("MERGE_CLIPS");
            pair.forEach(o.putArray("clip_ids")::add);
            return o;
        }
        if (t.matches(".*\\b(split|cut)\\b.*") && (m = AT.matcher(t)).find()) {
            ObjectNode o = op("SPLIT_CLIP").put("at_sec", num(m.group(1)));
            return withClip(o, c.selectedOrNull());
        }
        if (t.matches(".*\\btrim\\b.*")) {
            if ((m = RANGE.matcher(t)).find()) return op("TRIM_CLIP").put("clip_id", c.clip()).put("source_start", num(m.group(1))).put("source_end", num(m.group(2)));
            if ((m = FIRST_N.matcher(t)).find()) return op("TRIM_START").put("clip_id", c.clip()).put("seconds", num(m.group(1) != null ? m.group(1) : m.group(2)));
            if ((m = LAST_N.matcher(t)).find()) return op("TRIM_END").put("clip_id", c.clip()).put("seconds", num(m.group(1) != null ? m.group(1) : m.group(2)));
            throw new ClarifyException("How should the clip be trimmed? E.g. \"trim this clip from 5 to 20 seconds\" or \"trim the first 2 seconds\".");
        }
        if (t.matches(".*\\b(split|cut)\\b.*(clip|it|this|here).*")) throw new ClarifyException("At what time should I split? E.g. \"split the selected clip at 12 seconds\".");
        if (t.matches(".*\\bmove\\b.*") && !TO.matcher(t).find()) throw new ClarifyException("Where should the clip move to? E.g. \"move this clip to 30 seconds\".");
        if (t.matches(".*\\bmove\\b.*") && (m = TO.matcher(t)).find()) return op("MOVE_CLIP").put("clip_id", c.clip()).put("start_sec", num(m.group(1)));
        if (t.matches(".*\\b(duplicate|copy)\\b.*")) return op("DUPLICATE_CLIP").put("clip_id", c.clip());
        if (t.matches(".*\\breverse\\b.*")) return op("REVERSE_CLIP").put("clip_id", c.clip()).put("reversed", true);
        Double speed = null;
        if (t.matches(".*\\b(twice as fast|double (the )?speed|2x faster)\\b.*")) speed = 2.0;
        else if (t.matches(".*\\b(half (the )?speed|half as fast|twice as slow|slow motion|slow-mo)\\b.*")) speed = 0.5;
        if (speed == null && t.contains("speed") && (m = Pattern.compile(NUM + "\\s*(?:x|×)").matcher(t)).find()) speed = num(m.group(1));
        if (speed != null) return op("SET_SPEED").put("clip_id", c.clip()).put("speed", speed);
        if (t.matches("^(delete|remove)\\b.*\\b(clip|it|this)\\b.*")) return op("DELETE_CLIP").put("clip_id", c.clip());
        return null;
    }

    private ObjectNode op(String type) {
        return mapper.createObjectNode().put("operation", type);
    }

    private static ObjectNode withClip(ObjectNode o, String clip) {
        return clip == null ? o : o.put("clip_id", clip);
    }

    private static double num(String s) {
        return Double.parseDouble(s);
    }

    private static final class Ctx {
        final EditEngine.Description d;
        final String text;

        Ctx(EditEngine.Description d, String text) {
            this.d = d;
            this.text = text;
        }

        List<EditEngine.ClipInfo> media(String track) {
            return d.clips().stream().filter(c -> c.track().equals(track) && (c.kind().equals("video") || c.kind().equals("audio")))
                    .sorted(Comparator.comparingLong(EditEngine.ClipInfo::startMs)).toList();
        }

        String clip() {
            List<EditEngine.ClipInfo> v1 = media("V1");
            String[] ord = {"first", "second", "third", "fourth", "fifth"};
            for (int i = 0; i < ord.length; i++) if (text.contains(ord[i] + " clip") && v1.size() > i) return v1.get(i).alias();
            if (text.contains("last clip") && !v1.isEmpty()) return v1.get(v1.size() - 1).alias();
            if (d.selectedAlias() != null) return d.selectedAlias();
            List<String> last = lastTargets("clips");
            if (!last.isEmpty()) return last.get(0);
            return v1.size() == 1 ? v1.get(0).alias() : "selected";
        }

        String selectedOrNull() {
            return d.selectedAlias();
        }

        String textClip() {
            if (d.selectedAlias() != null && d.clips().stream().anyMatch(c -> c.alias().equals(d.selectedAlias()) && c.kind().equals("text"))) return d.selectedAlias();
            List<EditEngine.ClipInfo> texts = d.clips().stream().filter(c -> c.kind().equals("text")).toList();
            return texts.size() == 1 ? texts.get(0).alias() : null;
        }

        List<String> firstTwo() {
            List<EditEngine.ClipInfo> v1 = media("V1");
            return v1.size() < 2 ? null : List.of(v1.get(0).alias(), v1.get(1).alias());
        }

        List<String> selectedAndNext() {
            String s = d.selectedAlias();
            if (s == null) return null;
            EditEngine.ClipInfo sel = d.clips().stream().filter(c -> c.alias().equals(s)).findFirst().orElse(null);
            if (sel == null) return null;
            return media(sel.track()).stream().filter(c -> c.startMs() >= sel.endMs() - 40).findFirst().map(n -> List.of(s, n.alias())).orElse(null);
        }

        String lastEffect() {
            List<String> e = lastTargets("effects");
            return e.isEmpty() ? null : e.get(0);
        }

        @SuppressWarnings("unchecked")
        List<String> lastTargets(String key) {
            Object prev = d.context().get("previousCommandTargets");
            if (prev instanceof Map<?, ?> m && m.get(key) instanceof List<?> l) return (List<String>) l;
            return List.of();
        }

        @SuppressWarnings("unchecked")
        String lastAudioMedia() {
            List<Map<String, Object>> media = (List<Map<String, Object>>) d.context().get("media");
            return media.stream().filter(x -> "audio".equals(x.get("kind"))).map(x -> (String) x.get("id")).reduce((a, b) -> b).orElse(null);
        }
    }
}
