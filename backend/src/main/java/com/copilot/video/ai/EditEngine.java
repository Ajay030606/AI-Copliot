package com.copilot.video.ai;

import com.copilot.video.common.ApiException;
import com.copilot.video.effect.Effect;
import com.copilot.video.effect.EffectRepository;
import com.copilot.video.history.HistoryService;
import com.copilot.video.history.TimelineState;
import com.copilot.video.media.Video;
import com.copilot.video.media.VideoRepository;
import com.copilot.video.timeline.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

/**
 * Non-destructive timeline editing engine. Executes validated {@link EditOperation}s against timeline rows only
 * (original uploads are never touched). Each apply() is one atomic, undoable history step; dryRun() validates
 * a proposal by executing it inside a transaction that is always rolled back.
 */
@Service
@RequiredArgsConstructor
public class EditEngine {
    private static final long MIN_MS = TimelineService.MIN_CLIP_MS;
    private static final long JOIN_TOLERANCE_MS = 40;
    private static final Map<String, String> COLORS = Map.ofEntries(
            Map.entry("white", "#ffffff"), Map.entry("black", "#000000"), Map.entry("red", "#e5484d"), Map.entry("green", "#46a758"),
            Map.entry("blue", "#3e63dd"), Map.entry("yellow", "#f5d90a"), Map.entry("orange", "#f76b15"), Map.entry("purple", "#8e4ec6"),
            Map.entry("pink", "#d6409f"), Map.entry("gold", "#e2b93b"), Map.entry("cyan", "#00a2c7"), Map.entry("gray", "#8b8d98"),
            Map.entry("grey", "#8b8d98"));
    private static final Set<String> POSITIONS = Set.of("full", "center", "top", "bottom", "left", "right", "top-left", "top-right",
            "bottom-left", "bottom-right", "lower-third");

    private final TimelineTrackRepository trackRepo;
    private final TimelineClipRepository clipRepo;
    private final VideoRepository videoRepo;
    private final EffectRepository effectRepo;
    private final HistoryService history;
    private final ObjectMapper mapper;
    private final PlatformTransactionManager txManager;

    public record Result(List<String> messages, List<UUID> clipTargets, List<UUID> effectTargets) {}

    public record Aliases(Map<String, UUID> media, Map<String, UUID> clips, Map<String, UUID> effects) {
        public String clipAlias(UUID id) { return reverse(clips, id); }
        public String effectAlias(UUID id) { return reverse(effects, id); }
        private static String reverse(Map<String, UUID> m, UUID id) {
            return m.entrySet().stream().filter(e -> e.getValue().equals(id)).map(Map.Entry::getKey).findFirst().orElse(null);
        }
    }

    /** Compact clip facts for the rule-based parser. */
    public record ClipInfo(String alias, String track, String kind, long startMs, long endMs) {}

    public record Description(Map<String, Object> context, Aliases aliases, List<ClipInfo> clips, String selectedAlias) {}

    // ------------------------------------------------------------------ context for the AI

    @Transactional(readOnly = true)
    public Description describe(UUID projectId, UUID selectedClipId, List<UUID> lastClips, List<UUID> lastEffects) {
        Map<String, UUID> mediaAlias = new LinkedHashMap<>();
        Map<UUID, String> mediaName = new HashMap<>();
        List<Map<String, Object>> media = new ArrayList<>();
        List<Video> vids = new ArrayList<>(videoRepo.findByProject_IdOrderByCreatedAtDesc(projectId));
        Collections.reverse(vids);
        for (Video v : vids) {
            String a = "m" + (mediaAlias.size() + 1);
            mediaAlias.put(a, v.getId());
            mediaName.put(v.getId(), a);
            media.add(map("id", a, "name", v.getOriginalFilename(), "kind", v.getContentType().startsWith("video/") ? "video" : "audio",
                    "durationSec", v.getDurationMs() == null ? null : v.getDurationMs() / 1000.0));
        }
        List<TimelineTrack> tracks = trackRepo.findByProject_IdOrderByPositionAsc(projectId);
        Map<UUID, List<Effect>> fx = effectsByClip(projectId);
        List<TimelineClip> all = new ArrayList<>(clipRepo.findByTrack_Project_IdOrderByStartMsAsc(projectId));
        all.sort(Comparator.comparingInt((TimelineClip c) -> c.getTrack().getPosition()).thenComparingLong(TimelineClip::getStartMs));
        Map<String, UUID> clipAlias = new LinkedHashMap<>();
        Map<String, UUID> fxAlias = new LinkedHashMap<>();
        List<Map<String, Object>> clips = new ArrayList<>();
        List<Map<String, Object>> effects = new ArrayList<>();
        List<ClipInfo> infos = new ArrayList<>();
        long duration = 0;
        for (TimelineClip c : all) {
            String a = "c" + (clipAlias.size() + 1);
            clipAlias.put(a, c.getId());
            duration = Math.max(duration, c.getStartMs() + c.getDurationMs());
            List<String> fxIds = new ArrayList<>();
            for (Effect e : fx.getOrDefault(c.getId(), List.of())) {
                String ea = "e" + (fxAlias.size() + 1);
                fxAlias.put(ea, e.getId());
                fxIds.add(ea);
                effects.add(map("id", ea, "kind", EffectNames.kind(e.getEffectType()), "clip", a, "params", params(e)));
            }
            String kind = kindOf(c, fx.getOrDefault(c.getId(), List.of()));
            infos.add(new ClipInfo(a, c.getTrack().getName(), kind, c.getStartMs(), c.getStartMs() + c.getDurationMs()));
            Map<String, Object> m = map("id", a, "track", c.getTrack().getName(), "kind", kind,
                    "name", c.getVideo() != null ? c.getVideo().getOriginalFilename() : null,
                    "media", c.getVideo() != null ? mediaName.get(c.getVideo().getId()) : null,
                    "startSec", sec(c.getStartMs()), "endSec", sec(c.getStartMs() + c.getDurationMs()));
            if (c.getVideo() != null) {
                m.put("sourceInSec", sec(c.getSourceInMs()));
                m.put("sourceOutSec", sec(c.getSourceInMs() + c.sourceSpanMs()));
                m.put("speed", c.getSpeed());
                if (c.isReversed()) m.put("reversed", true);
                m.put("volume", c.getVolume());
            }
            if (!fxIds.isEmpty()) m.put("effects", fxIds);
            clips.add(m);
        }
        Aliases aliases = new Aliases(mediaAlias, clipAlias, fxAlias);
        String selected = selectedClipId == null ? null : aliases.clipAlias(selectedClipId);
        List<String> lc = lastClips.stream().map(aliases::clipAlias).filter(Objects::nonNull).toList();
        List<String> le = lastEffects.stream().map(aliases::effectAlias).filter(Objects::nonNull).toList();
        Map<String, Object> ctx = map("timelineDurationSec", sec(duration), "selectedClip", selected,
                "previousCommandTargets", map("clips", lc, "effects", le),
                "tracks", tracks.stream().map(t -> map("name", t.getName(), "type", t.getTrackType().name(), "label", t.getLabel(),
                        "locked", t.isLocked(), "muted", t.isMuted())).toList(),
                "media", media, "clips", clips, "effects", effects);
        return new Description(ctx, aliases, infos, selected);
    }

    // ------------------------------------------------------------------ execution

    @Transactional
    public Result apply(UUID projectId, List<EditOperation> ops, String label) {
        TimelineState before = history.capture(projectId);
        Result r = run(projectId, ops);
        history.record(projectId, label, before);
        return r;
    }

    /** Validates by executing for real inside a transaction that is always rolled back. */
    public Result dryRun(UUID projectId, List<EditOperation> ops) {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        return tx.execute(status -> {
            status.setRollbackOnly();
            return run(projectId, ops);
        });
    }

    private Result run(UUID projectId, List<EditOperation> ops) {
        if (ops == null || ops.isEmpty()) throw ApiException.badRequest("No operations to apply");
        if (ops.size() > 20) throw ApiException.badRequest("Too many operations in one command (max 20)");
        Work w = new Work(projectId);
        List<String> done = new ArrayList<>();
        for (EditOperation op : ops) {
            if (op == null || op.operation() == null) throw ApiException.badRequest("Operation type is missing");
            done.add(w.run(op));
        }
        w.finish();
        return new Result(done, new ArrayList<>(w.clipTargets), new ArrayList<>(w.effectTargets));
    }

    private final class Work {
        final List<TimelineTrack> tracks;
        final List<TimelineClip> clips;
        final Map<UUID, List<Effect>> fx;
        final Set<TimelineTrack> dirtyTracks = new HashSet<>();
        final LinkedHashSet<UUID> clipTargets = new LinkedHashSet<>();
        final LinkedHashSet<UUID> effectTargets = new LinkedHashSet<>();

        Work(UUID projectId) {
            this.tracks = trackRepo.findByProject_IdOrderByPositionAsc(projectId);
            this.clips = new ArrayList<>(clipRepo.findByTrack_Project_IdOrderByStartMsAsc(projectId));
            this.fx = effectsByClip(projectId);
        }

        String run(EditOperation o) {
            return switch (o.operation()) {
                case TRIM_START -> trimEdge(o, true);
                case TRIM_END -> trimEdge(o, false);
                case TRIM_CLIP -> trimRange(o);
                case SPLIT_CLIP -> split(o);
                case MERGE_CLIPS -> merge(o);
                case DELETE_CLIP -> { TimelineClip c = target(o); unlocked(c); String n = name(c); remove(c); yield "Deleted " + n; }
                case DUPLICATE_CLIP -> duplicate(o);
                case MOVE_CLIP -> move(o);
                case SET_SPEED -> speed(o);
                case REVERSE_CLIP -> reverse(o);
                case ADD_EFFECT -> addEffect(o);
                case UPDATE_EFFECT -> updateEffect(o);
                case REMOVE_EFFECT -> removeEffect(o);
                case ADJUST_COLOR -> adjustColor(o);
                case ADD_TRANSITION -> addTransition(o);
                case ADD_TEXT -> addText(o);
                case UPDATE_TEXT -> updateText(o);
                case ADD_AUDIO -> addAudio(o);
                case SET_VOLUME -> volume(o);
                case MUTE_ORIGINAL_AUDIO -> muteOriginal(o);
                case AUDIO_FADE -> audioFade(o);
            };
        }

        // ---------------- clip editing

        String trimEdge(EditOperation o, boolean head) {
            TimelineClip c = target(o);
            unlocked(c);
            long n = msReq(o.seconds(), "How many seconds should be trimmed?");
            if (n <= 0) throw ApiException.badRequest("Trim amount must be positive");
            if (c.getDurationMs() - n < MIN_MS) throw ApiException.badRequest("Trimming " + secs(n) + " would leave " + name(c) + " shorter than 0.1s");
            if (head) {
                if (c.getVideo() != null) c.setSourceInMs(c.getSourceInMs() + Math.round(n * c.getSpeed()));
                else c.setStartMs(c.getStartMs() + n);
            }
            c.setDurationMs(c.getDurationMs() - n);
            clipTargets.add(c.getId());
            return "Trimmed " + secs(n) + " from the " + (head ? "beginning" : "end") + " of " + name(c) + " (now " + secs(c.getDurationMs()) + ")";
        }

        String trimRange(EditOperation o) {
            TimelineClip c = target(o);
            unlocked(c);
            Double s0 = o.sourceStart() != null ? o.sourceStart() : o.startSec();
            Double e0 = o.sourceEnd() != null ? o.sourceEnd() : o.endSec();
            if (s0 == null || e0 == null) throw new ClarifyException("Which part should be kept? Give a start and end time, e.g. \"from 5 to 20 seconds\".");
            long s = Math.round(s0 * 1000), e = Math.round(e0 * 1000);
            if (s < 0 || e <= s) throw ApiException.badRequest("The trim range " + secs(s) + "–" + secs(e) + " is not valid");
            if (c.getVideo() != null) {
                long len = duration(c.getVideo());
                if (e > len + 5) throw ApiException.badRequest(name(c) + " is only " + secs(len) + " long, so it cannot be trimmed to " + secs(s) + "–" + secs(e));
                long dur = Math.round((Math.min(e, len) - s) / c.getSpeed());
                if (dur < MIN_MS) throw ApiException.badRequest("Trim range is too short");
                c.setSourceInMs(s);
                c.setDurationMs(dur);
                clipTargets.add(c.getId());
                return "Trimmed " + name(c) + " to source " + secs(s) + "–" + secs(Math.min(e, len)) + " (" + secs(dur) + " on the timeline, still starting at " + secs(c.getStartMs()) + ")";
            }
            if (e - s < MIN_MS) throw ApiException.badRequest("Trim range is too short");
            c.setStartMs(s);
            c.setDurationMs(e - s);
            clipTargets.add(c.getId());
            return "Set " + name(c) + " to " + secs(s) + "–" + secs(e);
        }

        String split(EditOperation o) {
            long at = msReq(o.atSec(), "At what time should the clip be split?");
            List<TimelineClip> targets;
            if (o.clipId() != null) targets = List.of(clip(o.clipId()));
            else {
                targets = clips.stream().filter(c -> c.getVideo() != null && !c.getTrack().isLocked()
                        && c.getStartMs() < at && at < c.getStartMs() + c.getDurationMs()).toList();
                if (targets.isEmpty()) throw ApiException.badRequest("No clip is under " + secs(at) + " to split");
            }
            for (TimelineClip c : new ArrayList<>(targets)) {
                unlocked(c);
                long end = c.getStartMs() + c.getDurationMs();
                if (at <= c.getStartMs() || at >= end) {
                    throw ApiException.badRequest(secs(at) + " is outside " + name(c) + " (" + secs(c.getStartMs()) + "–" + secs(end) + " on the timeline)");
                }
                if (at - c.getStartMs() < MIN_MS || end - at < MIN_MS) throw ApiException.badRequest("Split point is too close to the edge of " + name(c));
                TimelineClip right = cutAt(c, at);
                clipTargets.add(c.getId());
                clipTargets.add(right.getId());
            }
            return "Split " + (targets.size() == 1 ? name(targets.get(0)) : targets.size() + " clips") + " at " + secs(at);
        }

        String merge(EditOperation o) {
            List<TimelineClip> list = new ArrayList<>();
            if (o.clipIds() != null) for (String id : o.clipIds()) list.add(clip(id));
            if (list.size() < 2) throw new ClarifyException("Which two clips should be merged? Name both clips, e.g. \"merge the first two clips on V1\".");
            list = list.stream().distinct().sorted(Comparator.comparingLong(TimelineClip::getStartMs)).toList();
            TimelineClip a = list.get(0);
            for (int i = 1; i < list.size(); i++) {
                TimelineClip p = list.get(i - 1), b = list.get(i);
                if (!b.getTrack().getId().equals(a.getTrack().getId())) throw ApiException.badRequest("Only clips on the same track can be merged");
                if (p.getVideo() == null || b.getVideo() == null) throw ApiException.badRequest("Only media clips can be merged");
                long gap = b.getStartMs() - (p.getStartMs() + p.getDurationMs());
                if (Math.abs(gap) > JOIN_TOLERANCE_MS) throw ApiException.badRequest(name(p) + " and " + name(b) + " are not adjacent (" + secs(Math.abs(gap)) + " apart) — move them together first");
                if (!p.getVideo().getId().equals(b.getVideo().getId())) {
                    throw ApiException.badRequest("These clips come from different source files (" + name(p) + ", " + name(b)
                            + "), so they cannot become one clip without re-encoding. They already play back-to-back.");
                }
                long expected = p.getSourceInMs() + p.sourceSpanMs();
                if (Math.abs(b.getSourceInMs() - expected) > 60) {
                    throw ApiException.badRequest("These clips are not continuous in the source (" + secs(expected) + " vs " + secs(b.getSourceInMs()) + "), so merging would change the footage");
                }
                if (Math.abs(p.getSpeed() - b.getSpeed()) > 1e-6 || p.isReversed() || b.isReversed() || Math.abs(p.getVolume() - b.getVolume()) > 1e-6) {
                    throw ApiException.badRequest("Clips with different speed, direction or volume cannot be merged");
                }
                if (!effectSignature(p).equals(effectSignature(b))) throw ApiException.badRequest("Clips with different effects cannot be merged — make the effects match first");
            }
            for (TimelineClip c : list) unlocked(c);
            TimelineClip last = list.get(list.size() - 1);
            long end = last.getStartMs() + last.getDurationMs();
            List<Effect> aFx = fx.computeIfAbsent(a.getId(), k -> new ArrayList<>());
            new ArrayList<>(aFx).stream().filter(e -> isTail(e.getEffectType())).forEach(e -> { aFx.remove(e); effectRepo.delete(e); });
            for (Effect e : new ArrayList<>(fx.getOrDefault(last.getId(), List.of()))) {
                if (isTail(e.getEffectType())) { fx.get(last.getId()).remove(e); e.setClip(a); aFx.add(e); }
            }
            for (int i = 1; i < list.size(); i++) remove(list.get(i));
            a.setDurationMs(end - a.getStartMs());
            clipTargets.add(a.getId());
            return "Merged " + list.size() + " clips of " + name(a) + " into one (" + secs(a.getStartMs()) + "–" + secs(end) + ", source " + secs(a.getSourceInMs()) + "–" + secs(a.getSourceInMs() + a.sourceSpanMs()) + ")";
        }

        String duplicate(EditOperation o) {
            TimelineClip c = target(o);
            unlocked(c);
            long after = c.getStartMs() + c.getDurationMs();
            long start = o.startSec() != null ? ms(o.startSec()) : free(c.getTrack(), after, c.getDurationMs(), null) ? after : end(c.getTrack());
            TimelineClip copy = place(c.getTrack(), c.getVideo(), start, c.getDurationMs(), c.getSourceInMs());
            copy.setSpeed(c.getSpeed());
            copy.setReversed(c.isReversed());
            copy.setVolume(c.getVolume());
            for (Effect e : fx.getOrDefault(c.getId(), List.of())) attach(copy, e.getEffectType(), parse(e.getParameters()));
            clipTargets.add(copy.getId());
            return "Duplicated " + name(c) + " at " + secs(start);
        }

        String move(EditOperation o) {
            TimelineClip c = target(o);
            unlocked(c);
            if (o.startSec() == null && o.track() == null) throw new ClarifyException("Where should " + name(c) + " move to? Give a time like \"to 30 seconds\".");
            if (o.track() != null) {
                TimelineTrack t = track(o.track());
                unlocked(t);
                if (c.getVideo() != null) compatible(t, c.getVideo());
                else if (t.getTrackType() != c.getTrack().getTrackType()) throw ApiException.badRequest(name(c) + " must stay on a " + c.getTrack().getTrackType().name().toLowerCase() + " track");
                c.setTrack(t);
            }
            if (o.startSec() != null) {
                if (o.startSec() < 0) throw ApiException.badRequest("A clip cannot start before 0s");
                c.setStartMs(ms(o.startSec()));
            }
            clipTargets.add(c.getId());
            return "Moved " + name(c) + " to " + c.getTrack().getName() + " at " + secs(c.getStartMs());
        }

        String speed(EditOperation o) {
            TimelineClip c = target(o);
            unlocked(c);
            if (c.getVideo() == null) throw ApiException.badRequest("Speed can only be changed on video or audio clips");
            if (o.speed() == null) throw new ClarifyException("What speed? For example 2× (twice as fast) or 0.5× (half speed).");
            double s = o.speed();
            if (s < 0.25 || s > 4) throw ApiException.badRequest("Speed must be between 0.25× and 4×");
            long span = c.sourceSpanMs();
            long oldEnd = c.getStartMs() + c.getDurationMs();
            long newDur = Math.round(span / s);
            if (newDur < MIN_MS) throw ApiException.badRequest("The clip would be shorter than 0.1s");
            long delta = newDur - c.getDurationMs();
            List<TimelineClip> later = on(c.getTrack()).stream().filter(x -> x != c && x.getStartMs() >= oldEnd - 1).toList();
            later.forEach(x -> x.setStartMs(x.getStartMs() + delta));
            c.setSpeed(s);
            c.setDurationMs(newDur);
            clipTargets.add(c.getId());
            return String.format(Locale.ROOT, "Set %s to %s× speed (now %s on the timeline)%s", name(c), trim(s), secs(newDur),
                    later.isEmpty() || delta == 0 ? "" : "; shifted " + later.size() + " later clip" + (later.size() == 1 ? "" : "s") + " on " + c.getTrack().getName());
        }

        String reverse(EditOperation o) {
            TimelineClip c = target(o);
            unlocked(c);
            if (c.getVideo() == null) throw ApiException.badRequest("Only media clips can be reversed");
            boolean r = o.reversed() == null || o.reversed();
            c.setReversed(r);
            clipTargets.add(c.getId());
            return (r ? "Marked " + name(c) + " to play in reverse" : "Set " + name(c) + " to play forwards") + " (non-destructive flag; rendered at export)";
        }

        // ---------------- effects

        String addEffect(EditOperation o) {
            String type = effectType(o.effect(), "Which effect? Available: fire, smoke, glitch, glow, blur, black-and-white.");
            if (EffectNames.COLOR.equals(type)) return adjustColor(o);
            if (!EffectNames.OVERLAYS.contains(type) && !EffectNames.FILTERS.contains(type)) throw ApiException.badRequest(EffectNames.label(type) + " is not a visual effect");
            ObjectNode p = mapper.createObjectNode();
            p.put("opacity", unit(o.opacity(), EffectNames.FIRE.equals(type) ? 0.85 : EffectNames.SMOKE.equals(type) ? 0.6 : 1.0, "opacity"));
            if (EffectNames.FILTERS.contains(type) && !EffectNames.BW.equals(type)) p.put("intensity", unit(o.intensity(), defaultIntensity(type), "intensity"));
            position(p, o);
            boolean hasRange = o.startSec() != null && o.endSec() != null;
            if (EffectNames.OVERLAYS.contains(type) || (hasRange && o.clipId() == null)) {
                long s, e;
                if (hasRange) { s = ms(o.startSec()); e = ms(o.endSec()); }
                else if (o.clipId() != null) { TimelineClip host = clip(o.clipId()); s = host.getStartMs(); e = s + host.getDurationMs(); }
                else if (o.startSec() != null && o.durationSec() != null) { s = ms(o.startSec()); e = s + ms(o.durationSec()); }
                else throw new ClarifyException("When should the " + EffectNames.label(type).toLowerCase() + " appear? Give a time range (e.g. 10 to 15 seconds) or select a clip.");
                if (s < 0 || e - s < MIN_MS) throw ApiException.badRequest("Invalid time range " + secs(s) + "–" + secs(e));
                TimelineTrack t = overlayTrack();
                unlocked(t);
                for (TimelineClip x : on(t)) {
                    if (s < x.getStartMs() + x.getDurationMs() && x.getStartMs() < e) {
                        throw new ApiException(HttpStatus.CONFLICT, t.getName() + " already has " + name(x) + " at " + secs(x.getStartMs()) + "–"
                                + secs(x.getStartMs() + x.getDurationMs()) + "; choose another time range or remove it first");
                    }
                }
                TimelineClip c = place(t, null, s, e - s, 0);
                Effect fe = attach(c, type, p);
                clipTargets.add(c.getId());
                effectTargets.add(fe.getId());
                return String.format(Locale.ROOT, "Added %s on %s from %s to %s%s", EffectNames.label(type), t.getName(), secs(s), secs(e),
                        EffectNames.OVERLAYS.contains(type) ? " at " + pct(p.path("opacity").asDouble()) + " opacity" : " (applies to the video underneath)");
            }
            TimelineClip c = target(o);
            unlocked(c);
            if (c.getVideo() == null || !c.getVideo().getContentType().startsWith("video/")) throw ApiException.badRequest(EffectNames.label(type) + " can only be applied to a video clip");
            Effect existing = find(c, type);
            if (existing != null) {
                ObjectNode cur = parse(existing.getParameters());
                cur.setAll(p);
                existing.setParameters(cur.toString());
                effectTargets.add(existing.getId());
                clipTargets.add(c.getId());
                return "Updated " + EffectNames.label(type) + " on " + name(c);
            }
            Effect fe = attach(c, type, p);
            effectTargets.add(fe.getId());
            clipTargets.add(c.getId());
            return "Applied " + EffectNames.label(type) + " to " + name(c) + (p.has("intensity") ? " (intensity " + pct(p.path("intensity").asDouble()) + ")" : "");
        }

        String updateEffect(EditOperation o) {
            List<Effect> list = effects(o);
            if (o.opacity() == null && o.intensity() == null && o.position() == null && o.x() == null && o.y() == null && o.scale() == null
                    && o.startSec() == null && o.endSec() == null && o.durationSec() == null) {
                throw new ClarifyException("What should change on the effect — opacity, intensity, position or timing?");
            }
            for (Effect e : list) {
                TimelineClip host = hostOf(e);
                unlocked(host);
                ObjectNode p = parse(e.getParameters());
                if (o.opacity() != null) p.put("opacity", unit(o.opacity(), 1, "opacity"));
                if (o.intensity() != null) p.put("intensity", unit(o.intensity(), 0.5, "intensity"));
                position(p, o);
                e.setParameters(p.toString());
                if (host.getVideo() == null && (o.startSec() != null || o.endSec() != null || o.durationSec() != null)) {
                    long s = o.startSec() != null ? ms(o.startSec()) : host.getStartMs();
                    long end = o.endSec() != null ? ms(o.endSec()) : o.durationSec() != null ? s + ms(o.durationSec()) : s + host.getDurationMs();
                    if (s < 0 || end - s < MIN_MS) throw ApiException.badRequest("Invalid effect timing");
                    host.setStartMs(s);
                    host.setDurationMs(end - s);
                }
                effectTargets.add(e.getId());
                clipTargets.add(host.getId());
            }
            Effect first = list.get(0);
            List<String> what = new ArrayList<>();
            if (o.opacity() != null) what.add("opacity " + pct(unit(o.opacity(), 1, "opacity")));
            if (o.intensity() != null) what.add("intensity " + pct(o.intensity()));
            if (o.position() != null || o.x() != null || o.y() != null || o.scale() != null) what.add("position");
            if (o.startSec() != null || o.endSec() != null || o.durationSec() != null) what.add("timing");
            return "Set " + String.join(", ", what) + " on " + (list.size() == 1 ? EffectNames.label(first.getEffectType()) : list.size() + " effects");
        }

        String removeEffect(EditOperation o) {
            List<Effect> list = effects(o);
            for (Effect e : list) {
                TimelineClip host = hostOf(e);
                unlocked(host);
                if (host.getVideo() == null) remove(host);
                else { fx.get(host.getId()).remove(e); effectRepo.delete(e); clipTargets.add(host.getId()); }
            }
            return "Removed " + (list.size() == 1 ? EffectNames.label(list.get(0).getEffectType()) : list.size() + " effects");
        }

        String adjustColor(EditOperation o) {
            if (o.brightness() == null && o.contrast() == null && o.saturation() == null) throw new ClarifyException("Which adjustment — brightness, contrast or saturation — and by how much?");
            TimelineClip c = target(o);
            unlocked(c);
            if (c.getVideo() == null || !c.getVideo().getContentType().startsWith("video/")) throw ApiException.badRequest("Colour adjustments apply to video clips");
            Effect e = find(c, EffectNames.COLOR);
            ObjectNode p = e != null ? parse(e.getParameters()) : mapper.createObjectNode();
            List<String> what = new ArrayList<>();
            if (o.brightness() != null) { p.put("brightness", factor(o.brightness(), "brightness")); what.add("brightness " + pct(o.brightness())); }
            if (o.contrast() != null) { p.put("contrast", factor(o.contrast(), "contrast")); what.add("contrast " + pct(o.contrast())); }
            if (o.saturation() != null) { p.put("saturation", factor(o.saturation(), "saturation")); what.add("saturation " + pct(o.saturation())); }
            if (e == null) e = attach(c, EffectNames.COLOR, p); else e.setParameters(p.toString());
            effectTargets.add(e.getId());
            clipTargets.add(c.getId());
            return "Set " + String.join(", ", what) + " on " + name(c);
        }

        // ---------------- transitions

        String addTransition(EditOperation o) {
            String kind = o.transition() != null ? o.transition() : o.effect();
            String type = effectType(kind, "Which transition? Fade in, fade out, cross dissolve or glitch.");
            if (EffectNames.GLITCH.equals(type)) type = EffectNames.GLITCH_TRANSITION;
            if (!EffectNames.TRANSITIONS.contains(type)) throw ApiException.badRequest(EffectNames.label(type) + " is not a transition");
            double d = o.durationSec() != null ? o.durationSec() : 1.0;
            if (d < 0.1 || d > 10) throw ApiException.badRequest("Transition duration must be between 0.1s and 10s");
            ObjectNode p = mapper.createObjectNode();
            p.put("duration", d);
            TimelineClip host;
            String desc;
            if (EffectNames.FADE_IN.equals(type) || EffectNames.FADE_OUT.equals(type)) {
                host = target(o);
                unlocked(host);
                if (ms(d) > host.getDurationMs()) throw ApiException.badRequest("A " + trim(d) + "s fade is longer than " + name(host));
                desc = "Added a " + trim(d) + "s " + EffectNames.label(type).toLowerCase() + " to " + name(host);
            } else {
                TimelineClip[] pair = pair(o);
                TimelineClip a = pair[0], b = pair[1];
                unlocked(a);
                long dms = ms(d);
                if (dms > a.getDurationMs() || dms > b.getDurationMs()) throw ApiException.badRequest("The transition is longer than one of the clips");
                p.put("fromClipId", a.getId().toString());
                host = b;
                clipTargets.add(a.getId());
                desc = "Added a " + trim(d) + "s " + EffectNames.label(type).toLowerCase() + " between " + name(a) + " and " + name(b) + " at " + secs(b.getStartMs());
            }
            Effect e = find(host, type);
            if (e != null) e.setParameters(p.toString()); else e = attach(host, type, p);
            effectTargets.add(e.getId());
            clipTargets.add(host.getId());
            return desc;
        }

        TimelineClip[] pair(EditOperation o) {
            if (o.fromClipId() != null && o.toClipId() != null) {
                TimelineClip a = clip(o.fromClipId()), b = clip(o.toClipId());
                if (a.getStartMs() > b.getStartMs()) { TimelineClip t = a; a = b; b = t; }
                if (!a.getTrack().getId().equals(b.getTrack().getId()) || Math.abs(b.getStartMs() - (a.getStartMs() + a.getDurationMs())) > JOIN_TOLERANCE_MS) {
                    throw ApiException.badRequest(name(a) + " and " + name(b) + " must touch on the same track for a transition");
                }
                return new TimelineClip[]{a, b};
            }
            String id = o.toClipId() != null ? o.toClipId() : o.clipId() != null ? o.clipId() : o.fromClipId();
            if (id != null) {
                TimelineClip c = clip(id);
                Optional<TimelineClip> prev = on(c.getTrack()).stream().filter(x -> x != c && x.getVideo() != null
                        && Math.abs(x.getStartMs() + x.getDurationMs() - c.getStartMs()) <= JOIN_TOLERANCE_MS).findFirst();
                if (prev.isPresent() && o.fromClipId() == null) return new TimelineClip[]{prev.get(), c};
                Optional<TimelineClip> next = on(c.getTrack()).stream().filter(x -> x != c && x.getVideo() != null
                        && Math.abs(c.getStartMs() + c.getDurationMs() - x.getStartMs()) <= JOIN_TOLERANCE_MS).findFirst();
                if (next.isPresent()) return new TimelineClip[]{c, next.get()};
                throw ApiException.badRequest(name(c) + " has no touching clip on " + c.getTrack().getName() + " to transition to");
            }
            List<TimelineClip[]> cuts = new ArrayList<>();
            for (TimelineTrack t : tracks) {
                if (t.getTrackType() != TrackType.VIDEO) continue;
                List<TimelineClip> l = on(t);
                for (int i = 1; i < l.size(); i++) {
                    if (Math.abs(l.get(i).getStartMs() - (l.get(i - 1).getStartMs() + l.get(i - 1).getDurationMs())) <= JOIN_TOLERANCE_MS) cuts.add(new TimelineClip[]{l.get(i - 1), l.get(i)});
                }
            }
            if (cuts.size() == 1) return cuts.get(0);
            if (cuts.isEmpty()) throw ApiException.badRequest("A transition needs two clips that touch on the same video track — there are none yet");
            throw new ClarifyException("There are " + cuts.size() + " cuts on the timeline. Which one? Select the clip after the cut, or say e.g. \"between clip 1 and clip 2\".");
        }

        // ---------------- text

        String addText(EditOperation o) {
            if (o.text() == null || o.text().isBlank()) throw new ClarifyException("What should the text say?");
            long s = o.startSec() != null ? ms(o.startSec()) : 0;
            long d = o.durationSec() != null ? ms(o.durationSec()) : o.endSec() != null ? ms(o.endSec()) - s : 3000;
            if (s < 0 || d < MIN_MS) throw ApiException.badRequest("Invalid text timing");
            TimelineTrack t = tracks.stream().filter(x -> x.getTrackType() == TrackType.TEXT).findFirst().orElseThrow(() -> ApiException.notFound("Text track"));
            unlocked(t);
            if (!free(t, s, d, null)) throw new ApiException(HttpStatus.CONFLICT, "There is already text on " + t.getName() + " between " + secs(s) + " and " + secs(s + d));
            ObjectNode p = mapper.createObjectNode();
            p.put("text", o.text().trim());
            p.put("color", color(o.color(), "#ffffff"));
            p.put("fontSize", fontSize(o.fontSize(), 64));
            p.put("position", textPosition(o.position(), "center"));
            p.put("opacity", 1.0);
            TimelineClip c = place(t, null, s, d, 0);
            Effect e = attach(c, EffectNames.TEXT, p);
            clipTargets.add(c.getId());
            effectTargets.add(e.getId());
            return "Added text \"" + o.text().trim() + "\" on " + t.getName() + " from " + secs(s) + " to " + secs(s + d);
        }

        String updateText(EditOperation o) {
            TimelineClip c;
            if (o.clipId() != null) c = clip(o.clipId());
            else {
                List<TimelineClip> texts = clips.stream().filter(x -> find(x, EffectNames.TEXT) != null).toList();
                if (texts.size() != 1) throw new ClarifyException(texts.isEmpty() ? "There is no text on the timeline yet." : "Which text clip? Select it on the T1 track first.");
                c = texts.get(0);
            }
            Effect e = find(c, EffectNames.TEXT);
            if (e == null) throw ApiException.badRequest(name(c) + " is not a text clip");
            unlocked(c);
            ObjectNode p = parse(e.getParameters());
            List<String> what = new ArrayList<>();
            if (o.text() != null && !o.text().isBlank()) { p.put("text", o.text().trim()); what.add("text to \"" + o.text().trim() + "\""); }
            if (o.color() != null) { p.put("color", color(o.color(), "#ffffff")); what.add("colour " + p.path("color").asText()); }
            if (o.fontSize() != null) { p.put("fontSize", fontSize(o.fontSize(), 64)); what.add("size " + p.path("fontSize").asInt() + "px"); }
            if (o.position() != null) { p.put("position", textPosition(o.position(), "center")); what.add("position " + p.path("position").asText()); }
            if (o.opacity() != null) { p.put("opacity", unit(o.opacity(), 1, "opacity")); what.add("opacity " + pct(o.opacity())); }
            if (o.startSec() != null) { c.setStartMs(ms(o.startSec())); what.add("start " + secs(c.getStartMs())); }
            if (o.durationSec() != null) {
                if (ms(o.durationSec()) < MIN_MS) throw ApiException.badRequest("Text duration is too short");
                c.setDurationMs(ms(o.durationSec())); what.add("duration " + secs(c.getDurationMs()));
            }
            if (what.isEmpty()) throw new ClarifyException("What should change on the text — content, colour, size, position or duration?");
            e.setParameters(p.toString());
            clipTargets.add(c.getId());
            effectTargets.add(e.getId());
            return "Changed " + String.join(", ", what);
        }

        // ---------------- audio

        String addAudio(EditOperation o) {
            if (o.mediaId() == null) throw new ClarifyException("Which uploaded audio file should be used?");
            Video v = videoRepo.findById(uuid(o.mediaId(), "media")).filter(x -> x.getProject().getId().equals(tracks.get(0).getProject().getId()))
                    .orElseThrow(() -> ApiException.badRequest("That media file is not in this project"));
            TimelineTrack t = track(o.track() != null ? o.track() : "A2");
            if (t.getTrackType() != TrackType.AUDIO) throw ApiException.badRequest("Background music goes on an audio track (A1–A3)");
            unlocked(t);
            long s = o.startSec() != null ? ms(o.startSec()) : 0;
            long d = duration(v);
            if (!free(t, s, d, null)) throw new ApiException(HttpStatus.CONFLICT, t.getName() + " already has audio between " + secs(s) + " and " + secs(s + d));
            TimelineClip c = place(t, v, s, d, 0);
            if (o.volume() != null) c.setVolume(gain(o.volume()));
            clipTargets.add(c.getId());
            return "Added " + v.getOriginalFilename() + " to " + t.getName() + " at " + secs(s) + (o.volume() != null ? " at " + pct(c.getVolume()) + " volume" : "");
        }

        String volume(EditOperation o) {
            if (o.volume() == null) throw new ClarifyException("What volume? For example 30% or 150%.");
            double g = gain(o.volume());
            List<TimelineClip> list;
            String where;
            if (o.clipId() != null) { TimelineClip c = clip(o.clipId()); list = List.of(c); where = name(c); }
            else if (o.track() != null) {
                TimelineTrack t = track(o.track());
                list = on(t).stream().filter(c -> c.getVideo() != null).toList();
                if (list.isEmpty()) throw ApiException.badRequest("There is no audio on " + t.getName() + (t.getName().equals("A2") ? " — add background music first" : ""));
                where = t.getName() + " (" + list.size() + " clip" + (list.size() == 1 ? "" : "s") + ")";
            } else throw new ClarifyException("Whose volume — the selected clip, the original audio or the background music?");
            for (TimelineClip c : list) {
                unlocked(c);
                if (c.getVideo() == null) throw ApiException.badRequest(name(c) + " has no audio");
                c.setVolume(g);
                clipTargets.add(c.getId());
            }
            return "Set volume of " + where + " to " + pct(g);
        }

        String muteOriginal(EditOperation o) {
            boolean mute = o.muted() == null || o.muted();
            TimelineTrack a1 = track("A1");
            a1.setMuted(mute);
            dirtyTracks.add(a1);
            int n = 0;
            for (TimelineClip c : clips) {
                if (c.getVideo() == null || c.getTrack().getTrackType() != TrackType.VIDEO || c.getTrack().isLocked()) continue;
                if (mute) { c.setVolume(0); n++; } else if (c.getVolume() == 0) { c.setVolume(1); n++; }
                clipTargets.add(c.getId());
            }
            return (mute ? "Muted" : "Unmuted") + " the original audio (track A1" + (n > 0 ? " and the sound of " + n + " video clip" + (n == 1 ? "" : "s") : "") + ")";
        }

        String audioFade(EditOperation o) {
            boolean in = !"out".equalsIgnoreCase(o.direction());
            if (o.direction() == null) throw new ClarifyException("Fade the audio in or out?");
            double d = o.durationSec() != null ? o.durationSec() : 2.0;
            if (d < 0.1 || d > 30) throw ApiException.badRequest("Fade duration must be between 0.1s and 30s");
            TimelineClip c;
            if (o.clipId() != null) c = clip(o.clipId());
            else if (o.track() != null) {
                List<TimelineClip> l = on(track(o.track())).stream().filter(x -> x.getVideo() != null).toList();
                if (l.isEmpty()) throw ApiException.badRequest("There is no audio on " + o.track().toUpperCase());
                c = in ? l.get(0) : l.get(l.size() - 1);
            } else throw new ClarifyException("Which audio should fade — the background music or the selected clip?");
            unlocked(c);
            if (c.getVideo() == null) throw ApiException.badRequest(name(c) + " has no audio");
            if (ms(d) > c.getDurationMs()) throw ApiException.badRequest("The fade is longer than " + name(c));
            String type = in ? EffectNames.AUDIO_FADE_IN : EffectNames.AUDIO_FADE_OUT;
            ObjectNode p = mapper.createObjectNode();
            p.put("duration", d);
            Effect e = find(c, type);
            if (e != null) e.setParameters(p.toString()); else e = attach(c, type, p);
            clipTargets.add(c.getId());
            effectTargets.add(e.getId());
            return "Audio fades " + (in ? "in" : "out") + " over " + trim(d) + "s on " + name(c) + " (" + c.getTrack().getName() + ")";
        }

        // ---------------- validation + persistence

        void finish() {
            for (TimelineTrack t : tracks) {
                List<TimelineClip> list = on(t);
                for (int i = 1; i < list.size(); i++) {
                    TimelineClip p = list.get(i - 1);
                    if (list.get(i).getStartMs() < p.getStartMs() + p.getDurationMs()) {
                        throw new ApiException(HttpStatus.CONFLICT, "That edit would make " + name(p) + " and " + name(list.get(i)) + " overlap on " + t.getName());
                    }
                }
            }
            for (TimelineClip c : clips) {
                if (c.getStartMs() < 0) throw ApiException.badRequest(name(c) + " would start before 0s");
                if (c.getDurationMs() < MIN_MS) throw ApiException.badRequest(name(c) + " would be shorter than 0.1s");
                if (c.getVideo() != null) {
                    long len = duration(c.getVideo());
                    if (c.getSourceInMs() < 0 || c.getSourceInMs() + c.sourceSpanMs() > len + 5) throw ApiException.badRequest(name(c) + " would run past the end of its source file");
                }
                for (Effect e : fx.getOrDefault(c.getId(), List.of())) {
                    e.setStartMs(c.getStartMs());
                    e.setEndMs(c.getStartMs() + c.getDurationMs());
                    effectRepo.save(e);
                }
            }
            clipRepo.saveAll(clips);
            trackRepo.saveAll(dirtyTracks);
        }

        // ---------------- helpers

        TimelineClip cutAt(TimelineClip c, long at) {
            long offset = at - c.getStartMs();
            TimelineClip right = place(c.getTrack(), c.getVideo(), at, c.getDurationMs() - offset,
                    c.getVideo() != null ? c.getSourceInMs() + Math.round(offset * c.getSpeed()) : 0);
            right.setSpeed(c.getSpeed());
            right.setReversed(c.isReversed());
            right.setVolume(c.getVolume());
            for (Effect e : new ArrayList<>(fx.getOrDefault(c.getId(), List.of()))) {
                String type = e.getEffectType();
                if (isTail(type)) { fx.get(c.getId()).remove(e); e.setClip(right); fx.computeIfAbsent(right.getId(), k -> new ArrayList<>()).add(e); }
                else if (!isHead(type)) attach(right, type, parse(e.getParameters()));
            }
            c.setDurationMs(offset);
            return right;
        }

        TimelineClip place(TimelineTrack t, Video v, long start, long duration, long sourceIn) {
            TimelineClip c = new TimelineClip();
            c.setTrack(t);
            c.setVideo(v);
            c.setStartMs(start);
            c.setDurationMs(duration);
            c.setSourceInMs(sourceIn);
            c = clipRepo.save(c);
            clips.add(c);
            return c;
        }

        Effect attach(TimelineClip c, String type, ObjectNode params) {
            Effect e = new Effect();
            e.setProject(c.getTrack().getProject());
            e.setClip(c);
            e.setEffectType(type);
            e.setParameters(params.toString());
            e.setStartMs(c.getStartMs());
            e.setEndMs(c.getStartMs() + c.getDurationMs());
            e = effectRepo.save(e);
            fx.computeIfAbsent(c.getId(), k -> new ArrayList<>()).add(e);
            return e;
        }

        void remove(TimelineClip c) {
            List<Effect> list = fx.remove(c.getId());
            if (list != null) effectRepo.deleteAll(list);
            clips.remove(c);
            clipRepo.delete(c);
            clipTargets.remove(c.getId());
        }

        Effect find(TimelineClip c, String type) {
            return fx.getOrDefault(c.getId(), List.of()).stream().filter(e -> e.getEffectType().equals(type)).findFirst().orElse(null);
        }

        TimelineClip hostOf(Effect e) {
            return clips.stream().filter(c -> fx.getOrDefault(c.getId(), List.of()).contains(e)).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("That effect is no longer on the timeline"));
        }

        List<Effect> effects(EditOperation o) {
            if (o.effectId() != null) {
                UUID id = uuid(o.effectId(), "effect");
                Effect e = fx.values().stream().flatMap(List::stream).filter(x -> x.getId().equals(id)).findFirst()
                        .orElseThrow(() -> ApiException.badRequest("That effect is not on the timeline"));
                return List.of(e);
            }
            String type = o.effect() != null ? effectType(o.effect(), null) : o.transition() != null ? effectType(o.transition(), null) : null;
            if (EffectNames.GLITCH.equals(type) && o.transition() != null) type = EffectNames.GLITCH_TRANSITION;
            final String ft = type;
            List<Effect> list;
            if (o.clipId() != null) {
                TimelineClip c = clip(o.clipId());
                list = fx.getOrDefault(c.getId(), List.of()).stream().filter(e -> ft == null || e.getEffectType().equals(ft)).toList();
                if (list.isEmpty()) throw ApiException.badRequest(name(c) + " has no " + (ft == null ? "effects" : EffectNames.label(ft).toLowerCase()));
                if (ft == null && list.size() > 1) throw new ClarifyException(name(c) + " has " + list.size() + " effects — which one?");
            } else if (ft != null) {
                list = fx.values().stream().flatMap(List::stream).filter(e -> e.getEffectType().equals(ft)).toList();
                if (list.isEmpty()) throw ApiException.badRequest("There is no " + EffectNames.label(ft).toLowerCase() + " on the timeline");
            } else throw new ClarifyException("Which effect? Name it (e.g. the fire overlay) or select its clip.");
            return list;
        }

        String effectSignature(TimelineClip c) {
            return fx.getOrDefault(c.getId(), List.of()).stream().filter(e -> !EffectNames.TRANSITIONS.contains(e.getEffectType())
                            && !e.getEffectType().startsWith("audio.")).map(e -> e.getEffectType() + parse(e.getParameters())).sorted().toList().toString();
        }

        TimelineClip target(EditOperation o) {
            if (o.clipId() == null) throw new ClarifyException("Which clip? Select a clip on the timeline or describe it (e.g. \"the first clip\").");
            return clip(o.clipId());
        }

        TimelineClip clip(String id) {
            UUID u = uuid(id, "clip");
            return clips.stream().filter(c -> c.getId().equals(u)).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("That clip is not on the timeline (it may have been removed)"));
        }

        List<TimelineClip> on(TimelineTrack t) {
            return clips.stream().filter(c -> c.getTrack().getId().equals(t.getId())).sorted(Comparator.comparingLong(TimelineClip::getStartMs)).toList();
        }

        boolean free(TimelineTrack t, long s, long d, TimelineClip ignore) {
            return on(t).stream().filter(c -> c != ignore).noneMatch(c -> s < c.getStartMs() + c.getDurationMs() && c.getStartMs() < s + d);
        }

        long end(TimelineTrack t) {
            return on(t).stream().mapToLong(c -> c.getStartMs() + c.getDurationMs()).max().orElse(0);
        }

        TimelineTrack track(String name) {
            return tracks.stream().filter(t -> t.getName().equalsIgnoreCase(name.trim())).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("Unknown track " + name));
        }

        TimelineTrack overlayTrack() {
            return tracks.stream().filter(x -> x.getTrackType() == TrackType.OVERLAY).findFirst().orElseThrow(() -> ApiException.notFound("Overlay track"));
        }

        String name(TimelineClip c) {
            if (c.getVideo() != null) return c.getVideo().getOriginalFilename() + " (" + secs(c.getStartMs()) + ")";
            Effect e = fx.getOrDefault(c.getId(), List.of()).stream().findFirst().orElse(null);
            if (e == null) return "clip";
            return EffectNames.TEXT.equals(e.getEffectType()) ? "text \"" + parse(e.getParameters()).path("text").asText() + "\"" : EffectNames.label(e.getEffectType());
        }
    }

    // ------------------------------------------------------------------ static helpers

    private Map<UUID, List<Effect>> effectsByClip(UUID projectId) {
        Map<UUID, List<Effect>> m = new HashMap<>();
        effectRepo.findByProject_IdOrderByStartMsAsc(projectId).forEach(e -> {
            if (e.getClip() != null) m.computeIfAbsent(e.getClip().getId(), k -> new ArrayList<>()).add(e);
        });
        return m;
    }

    private static String kindOf(TimelineClip c, List<Effect> fx) {
        if (c.getVideo() != null) return c.getVideo().getContentType().startsWith("audio/") ? "audio" : c.getTrack().getTrackType() == TrackType.AUDIO ? "audio" : "video";
        if (fx.isEmpty()) return "empty";
        String t = fx.get(0).getEffectType();
        return EffectNames.TEXT.equals(t) ? "text" : EffectNames.OVERLAYS.contains(t) ? "overlay:" + EffectNames.kind(t) : "adjustment:" + EffectNames.kind(t);
    }

    private static boolean isTail(String type) {
        return EffectNames.FADE_OUT.equals(type) || EffectNames.AUDIO_FADE_OUT.equals(type);
    }

    private static boolean isHead(String type) {
        return EffectNames.FADE_IN.equals(type) || EffectNames.AUDIO_FADE_IN.equals(type) || EffectNames.DISSOLVE.equals(type)
                || EffectNames.GLITCH_TRANSITION.equals(type);
    }

    private static String effectType(String kind, String clarify) {
        if (kind == null || kind.isBlank()) {
            if (clarify == null) return null;
            throw new ClarifyException(clarify);
        }
        String k = kind.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (k.contains(".")) return k;
        if (k.equals("grayscale") || k.equals("monochrome") || k.equals("black_white")) k = "bw";
        if (k.equals("fade")) k = "fade_in";
        String t = EffectNames.KINDS.get(k);
        if (t == null) throw ApiException.badRequest("Unknown effect \"" + kind + "\" (available: fire, smoke, glitch, glow, blur, bw, fade_in, fade_out, cross_dissolve)");
        return t;
    }

    private static double defaultIntensity(String type) {
        return switch (type) { case EffectNames.GLITCH -> 0.6; case EffectNames.BLUR -> 0.4; default -> 0.5; };
    }

    private static void position(ObjectNode p, EditOperation o) {
        if (o.position() != null) {
            String pos = o.position().trim().toLowerCase(Locale.ROOT).replace(' ', '-');
            if (!POSITIONS.contains(pos)) throw ApiException.badRequest("Unknown position \"" + o.position() + "\" (use full, center, top, bottom, left, right or a corner)");
            p.put("position", pos);
        }
        if (o.x() != null) p.put("x", clampRange(o.x(), 0, 100, "x"));
        if (o.y() != null) p.put("y", clampRange(o.y(), 0, 100, "y"));
        if (o.scale() != null) p.put("scale", clampRange(o.scale(), 0.1, 1, "scale"));
    }

    private static String textPosition(String pos, String fallback) {
        if (pos == null) return fallback;
        String p = pos.trim().toLowerCase(Locale.ROOT).replace(' ', '-');
        if (!Set.of("top", "center", "bottom", "lower-third").contains(p)) throw ApiException.badRequest("Text position must be top, center, bottom or lower-third");
        return p;
    }

    private static String color(String c, String fallback) {
        if (c == null) return fallback;
        String v = c.trim().toLowerCase(Locale.ROOT);
        if (COLORS.containsKey(v)) return COLORS.get(v);
        if (v.matches("#?[0-9a-f]{6}")) return v.startsWith("#") ? v : "#" + v;
        throw ApiException.badRequest("Unknown colour \"" + c + "\" — use a name like red or a hex code like #ffcc00");
    }

    private static int fontSize(Double v, int fallback) {
        if (v == null) return fallback;
        if (v < 12 || v > 240) throw ApiException.badRequest("Font size must be between 12 and 240 px");
        return (int) Math.round(v);
    }

    /** 0..1 value; accepts percentages above 1 (e.g. 40 -> 0.4). */
    private static double unit(Double v, double fallback, String what) {
        if (v == null) return fallback;
        double x = v > 1 ? v / 100.0 : v;
        if (x < 0 || x > 1) throw ApiException.badRequest("Invalid " + what + " " + v);
        return Math.round(x * 1000) / 1000.0;
    }

    private static double gain(Double v) {
        double x = v > 2 ? v / 100.0 : v;
        if (x < 0 || x > 2) throw ApiException.badRequest("Volume must be between 0% and 200%");
        return Math.round(x * 1000) / 1000.0;
    }

    private static double factor(Double v, String what) {
        if (v < 0 || v > 3) throw ApiException.badRequest(what + " must be a multiplier between 0 and 3 (1 = unchanged)");
        return Math.round(v * 1000) / 1000.0;
    }

    private static double clampRange(double v, double lo, double hi, String what) {
        if (v < lo || v > hi) throw ApiException.badRequest(what + " must be between " + trim(lo) + " and " + trim(hi));
        return v;
    }

    private ObjectNode parse(String json) {
        try {
            return (ObjectNode) mapper.readTree(json == null ? "{}" : json);
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    private Object params(Effect e) {
        return parse(e.getParameters());
    }

    private static UUID uuid(String id, String what) {
        try {
            return UUID.fromString(id);
        } catch (Exception e) {
            throw ApiException.badRequest("Unknown " + what + " reference \"" + id + "\"");
        }
    }

    private static void unlocked(TimelineClip c) {
        unlocked(c.getTrack());
    }

    private static void unlocked(TimelineTrack t) {
        if (t.isLocked()) throw new ApiException(HttpStatus.CONFLICT, "Track " + t.getName() + " is locked");
    }

    private static void compatible(TimelineTrack t, Video v) {
        boolean isVideo = v.getContentType().startsWith("video/");
        if (t.getTrackType() == TrackType.TEXT) throw ApiException.badRequest("Text tracks cannot hold media clips");
        if ((t.getTrackType() == TrackType.VIDEO || t.getTrackType() == TrackType.OVERLAY) && !isVideo) {
            throw ApiException.badRequest(v.getOriginalFilename() + " is audio and cannot go on " + t.getName());
        }
    }

    private static long duration(Video v) {
        if (v.getDurationMs() == null || v.getDurationMs() <= 0) throw ApiException.badRequest(v.getOriginalFilename() + " has an unknown duration");
        return v.getDurationMs();
    }

    private static long ms(double sec) {
        return Math.round(sec * 1000);
    }

    private static long msReq(Double sec, String question) {
        if (sec == null) throw new ClarifyException(question);
        if (sec < 0) throw ApiException.badRequest("Times cannot be negative");
        return ms(sec);
    }

    private static double sec(long ms) {
        return ms / 1000.0;
    }

    private static String secs(long ms) {
        return String.format(Locale.ROOT, "%.1fs", ms / 1000.0);
    }

    private static String pct(double v) {
        return Math.round(v * 100) + "%";
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
