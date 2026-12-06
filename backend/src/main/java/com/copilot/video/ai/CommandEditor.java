package com.copilot.video.ai;

import com.copilot.video.common.ApiException;
import com.copilot.video.effect.Effect;
import com.copilot.video.effect.EffectRepository;
import com.copilot.video.history.HistoryService;
import com.copilot.video.history.TimelineState;
import com.copilot.video.media.Video;
import com.copilot.video.media.VideoRepository;
import com.copilot.video.timeline.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** Executes AI-produced timeline operations atomically as a single undoable step. */
@Service
@RequiredArgsConstructor
public class CommandEditor {
    private static final long MIN_MS = TimelineService.MIN_CLIP_MS;

    private final TimelineTrackRepository trackRepo;
    private final TimelineClipRepository clipRepo;
    private final VideoRepository videoRepo;
    private final EffectRepository effectRepo;
    private final HistoryService history;
    private final ObjectMapper mapper;

    /** Short ids ("m1", "c1") shown to the model, mapped back to database ids. */
    public record Aliases(Map<String, UUID> media, Map<String, UUID> clips) {}

    public record Description(Map<String, Object> context, Aliases aliases) {}

    @Transactional(readOnly = true)
    public Description describe(UUID projectId) {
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
                    "durationSec", v.getDurationMs() == null ? null : v.getDurationMs() / 1000.0, "uploadOrder", mediaAlias.size()));
        }
        Map<UUID, Effect> fx = effectsByClip(projectId);
        Map<String, UUID> clipAlias = new LinkedHashMap<>();
        List<Map<String, Object>> clips = new ArrayList<>();
        long duration = 0;
        for (TimelineClip c : clipRepo.findByTrack_Project_IdOrderByStartMsAsc(projectId)) {
            String a = "c" + (clipAlias.size() + 1);
            clipAlias.put(a, c.getId());
            Effect e = fx.get(c.getId());
            duration = Math.max(duration, c.getStartMs() + c.getDurationMs());
            clips.add(map("id", a, "track", c.getTrack().getName(),
                    "media", c.getVideo() != null ? mediaName.get(c.getVideo().getId()) : null,
                    "name", c.getVideo() != null ? c.getVideo().getOriginalFilename() : EffectNames.label(e != null ? e.getEffectType() : "effect"),
                    "startSec", c.getStartMs() / 1000.0, "endSec", (c.getStartMs() + c.getDurationMs()) / 1000.0,
                    "sourceInSec", c.getSourceInMs() / 1000.0,
                    "effect", e != null ? e.getEffectType() : null, "opacity", e != null ? opacity(e) : null));
        }
        List<Map<String, Object>> tracks = trackRepo.findByProject_IdOrderByPositionAsc(projectId).stream()
                .map(t -> map("name", t.getName(), "type", t.getTrackType().name(), "locked", t.isLocked(), "muted", t.isMuted()))
                .toList();
        return new Description(map("timelineDurationSec", duration / 1000.0, "tracks", tracks, "media", media, "clips", clips),
                new Aliases(mediaAlias, clipAlias));
    }

    @Transactional
    public List<String> apply(UUID projectId, JsonNode actions, Aliases aliases, String label) {
        TimelineState before = history.capture(projectId);
        Work w = new Work(projectId, aliases);
        List<String> done = new ArrayList<>();
        for (JsonNode a : actions) done.add(w.run(a));
        w.finish();
        history.record(projectId, label, before);
        return done;
    }

    private final class Work {
        final UUID projectId;
        final Aliases aliases;
        final List<TimelineTrack> tracks;
        final List<TimelineClip> clips;
        final Map<UUID, Effect> fx;

        Work(UUID projectId, Aliases aliases) {
            this.projectId = projectId;
            this.aliases = aliases;
            this.tracks = trackRepo.findByProject_IdOrderByPositionAsc(projectId);
            this.clips = new ArrayList<>(clipRepo.findByTrack_Project_IdOrderByStartMsAsc(projectId));
            this.fx = effectsByClip(projectId);
        }

        String run(JsonNode a) {
            String type = a.path("type").asText();
            return switch (type) {
                case "merge_media" -> merge(a);
                case "append_media" -> append(a);
                case "remove_clip" -> { TimelineClip c = clip(a); unlocked(c.getTrack()); remove(c); yield "Removed " + name(c); }
                case "move_clip" -> move(a);
                case "trim_clip" -> trim(a);
                case "split_clip" -> split(a);
                case "delete_range" -> deleteRange(a);
                case "close_gaps" -> closeGaps(a);
                case "reorder_clips" -> reorder(a);
                case "duplicate_clip" -> duplicate(a);
                case "set_track" -> setTrack(a);
                case "add_fire_overlay" -> addFire(a);
                case "set_fire_opacity" -> fireOpacity(a);
                case "remove_fire_overlays" -> removeFire();
                default -> throw ApiException.badRequest("Unsupported operation from AI: " + type);
            };
        }

        String merge(JsonNode a) {
            TimelineTrack t = a.hasNonNull("track") ? track(a.path("track").asText()) : track("V1");
            unlocked(t);
            List<Video> list = new ArrayList<>();
            if (a.path("media").isArray() && !a.path("media").isEmpty()) {
                for (JsonNode m : a.path("media")) list.add(video(m.asText()));
            } else {
                for (UUID id : aliases.media().values()) {
                    Video v = videoRepo.findById(id).orElseThrow();
                    if (v.getContentType().startsWith("video/")) list.add(v);
                }
            }
            if (list.size() < 1) throw ApiException.badRequest("There are no videos in the media library to merge");
            new ArrayList<>(on(t)).forEach(this::remove);
            long pos = ms(a, "startSec", 0);
            for (Video v : list) {
                compatible(t, v);
                place(t, v, pos, duration(v), 0);
                pos += duration(v);
            }
            return String.format("Merged %d clip%s back-to-back on %s (%s total)", list.size(), list.size() == 1 ? "" : "s", t.getName(), secs(pos));
        }

        String append(JsonNode a) {
            Video v = video(a.path("media").asText());
            TimelineTrack t = a.hasNonNull("track") ? track(a.path("track").asText())
                    : track(v.getContentType().startsWith("audio/") ? "A1" : "V1");
            unlocked(t);
            compatible(t, v);
            long start = ms(a, "startSec", end(t));
            place(t, v, start, duration(v), 0);
            return "Added " + v.getOriginalFilename() + " to " + t.getName() + " at " + secs(start);
        }

        String move(JsonNode a) {
            TimelineClip c = clip(a);
            unlocked(c.getTrack());
            if (a.hasNonNull("track")) {
                TimelineTrack t = track(a.path("track").asText());
                unlocked(t);
                if (c.getVideo() != null) compatible(t, c.getVideo());
                else if (t.getTrackType() != TrackType.OVERLAY) throw ApiException.badRequest("Effect clips stay on the overlay track");
                c.setTrack(t);
            }
            c.setStartMs(ms(a, "startSec", c.getStartMs()));
            return "Moved " + name(c) + " to " + c.getTrack().getName() + " at " + secs(c.getStartMs());
        }

        String trim(JsonNode a) {
            TimelineClip c = clip(a);
            unlocked(c.getTrack());
            long origin = c.getStartMs() - c.getSourceInMs();
            long newStart = ms(a, "newStartSec", c.getStartMs());
            long newEnd = ms(a, "newEndSec", c.getStartMs() + c.getDurationMs());
            if (c.getVideo() != null) {
                newStart = Math.max(newStart, origin);
                newEnd = Math.min(newEnd, origin + duration(c.getVideo()));
            }
            if (newStart < 0 || newEnd - newStart < MIN_MS) throw ApiException.badRequest("Trim would leave " + name(c) + " too short");
            if (c.getVideo() != null) c.setSourceInMs(newStart - origin);
            c.setStartMs(newStart);
            c.setDurationMs(newEnd - newStart);
            return "Trimmed " + name(c) + " to " + secs(newStart) + "–" + secs(newEnd);
        }

        String split(JsonNode a) {
            long at = ms(a, "atSec", -1);
            List<TimelineClip> targets = a.hasNonNull("clip") ? List.of(clip(a)) : clips.stream()
                    .filter(c -> c.getStartMs() < at && at < c.getStartMs() + c.getDurationMs() && !c.getTrack().isLocked()).toList();
            if (targets.isEmpty()) throw ApiException.badRequest("No clip under " + secs(at) + " to split");
            for (TimelineClip c : new ArrayList<>(targets)) {
                unlocked(c.getTrack());
                long end = c.getStartMs() + c.getDurationMs();
                if (at - c.getStartMs() < MIN_MS || end - at < MIN_MS) throw ApiException.badRequest("Split point is too close to the edge of " + name(c));
                cutAt(c, at);
            }
            return "Split " + targets.size() + " clip" + (targets.size() == 1 ? "" : "s") + " at " + secs(at);
        }

        String deleteRange(JsonNode a) {
            long rs = ms(a, "startSec", -1), re = ms(a, "endSec", -1);
            if (rs < 0 || re - rs < MIN_MS) throw ApiException.badRequest("Invalid range to delete");
            boolean ripple = a.path("ripple").asBoolean(true);
            int touched = 0;
            for (TimelineTrack t : tracks) {
                if (t.isLocked() || t.getTrackType() == TrackType.TEXT) continue;
                for (TimelineClip c : new ArrayList<>(on(t))) {
                    long s = c.getStartMs(), e = s + c.getDurationMs();
                    if (e <= rs || s >= re) continue;
                    touched++;
                    if (s >= rs && e <= re) remove(c);
                    else if (s < rs && e > re) { cutAt(c, re); c.setDurationMs(rs - s); }
                    else if (s < rs) c.setDurationMs(rs - s);
                    else { shiftIn(c, re - s); }
                }
                if (ripple) on(t).stream().filter(c -> c.getStartMs() >= re).forEach(c -> c.setStartMs(c.getStartMs() - (re - rs)));
            }
            if (touched == 0) throw ApiException.badRequest("Nothing on the timeline between " + secs(rs) + " and " + secs(re));
            return "Cut " + secs(rs) + "–" + secs(re) + (ripple ? " and closed the gap" : "");
        }

        String closeGaps(JsonNode a) {
            List<TimelineTrack> targets = a.hasNonNull("track") ? List.of(track(a.path("track").asText()))
                    : tracks.stream().filter(t -> !t.isLocked() && (t.getTrackType() == TrackType.VIDEO || t.getTrackType() == TrackType.AUDIO)).toList();
            for (TimelineTrack t : targets) {
                unlocked(t);
                long pos = 0;
                for (TimelineClip c : on(t)) { c.setStartMs(pos); pos += c.getDurationMs(); }
            }
            return "Closed gaps on " + String.join(", ", targets.stream().map(TimelineTrack::getName).toList());
        }

        String reorder(JsonNode a) {
            List<TimelineClip> order = new ArrayList<>();
            for (JsonNode n : a.path("clips")) order.add(clipById(n.asText()));
            if (order.size() < 2) throw ApiException.badRequest("Reordering needs at least two clips");
            TimelineTrack t = order.get(0).getTrack();
            if (order.stream().anyMatch(c -> c.getTrack() != t)) throw ApiException.badRequest("Clips to reorder must be on the same track");
            unlocked(t);
            long pos = order.stream().mapToLong(TimelineClip::getStartMs).min().orElse(0);
            for (TimelineClip c : order) { c.setStartMs(pos); pos += c.getDurationMs(); }
            return "Reordered " + order.size() + " clips on " + t.getName();
        }

        String duplicate(JsonNode a) {
            TimelineClip c = clip(a);
            unlocked(c.getTrack());
            long start = ms(a, "startSec", end(c.getTrack()));
            TimelineClip copy = place(c.getTrack(), c.getVideo(), start, c.getDurationMs(), c.getSourceInMs());
            copyEffect(c, copy);
            return "Duplicated " + name(c) + " at " + secs(start);
        }

        String setTrack(JsonNode a) {
            TimelineTrack t = track(a.path("track").asText());
            if (a.hasNonNull("muted")) t.setMuted(a.path("muted").asBoolean());
            if (a.hasNonNull("locked")) t.setLocked(a.path("locked").asBoolean());
            trackRepo.save(t);
            return "Track " + t.getName() + (t.isMuted() ? " muted" : " unmuted") + (t.isLocked() ? ", locked" : ", unlocked");
        }

        String addFire(JsonNode a) {
            TimelineTrack t = tracks.stream().filter(x -> x.getTrackType() == TrackType.OVERLAY).findFirst()
                    .orElseThrow(() -> ApiException.notFound("Overlay track"));
            unlocked(t);
            long s = ms(a, "startSec", -1), e = ms(a, "endSec", -1);
            if (s < 0 || e - s < MIN_MS) throw ApiException.badRequest("Invalid time range for the fire overlay");
            double op = clamp(a.path("opacity").asDouble(0.85));
            TimelineClip c = place(t, null, s, e - s, 0);
            Effect fe = new Effect();
            fe.setProject(t.getProject());
            fe.setClip(c);
            fe.setEffectType(EffectNames.FIRE);
            fe.setParameters(params(op));
            effectRepo.save(fe);
            fx.put(c.getId(), fe);
            return String.format("Added Fire Overlay on %s from %s to %s at %d%%", t.getName(), secs(s), secs(e), Math.round(op * 100));
        }

        String fireOpacity(JsonNode a) {
            double op = clamp(a.path("opacity").asDouble(-1));
            List<TimelineClip> fires = clips.stream().filter(c -> isFire(c)).toList();
            if (fires.isEmpty()) throw ApiException.badRequest("There is no fire overlay on the timeline yet");
            fires.forEach(c -> { unlocked(c.getTrack()); fx.get(c.getId()).setParameters(params(op)); });
            return String.format("Set %d fire overlay%s to %d%% opacity", fires.size(), fires.size() == 1 ? "" : "s", Math.round(op * 100));
        }

        String removeFire() {
            List<TimelineClip> fires = clips.stream().filter(this::isFire).toList();
            if (fires.isEmpty()) throw ApiException.badRequest("There is no fire overlay to remove");
            fires.forEach(c -> { unlocked(c.getTrack()); remove(c); });
            return "Removed " + fires.size() + " fire overlay" + (fires.size() == 1 ? "" : "s");
        }

        void finish() {
            for (TimelineTrack t : tracks) {
                List<TimelineClip> list = on(t);
                for (int i = 1; i < list.size(); i++) {
                    TimelineClip p = list.get(i - 1);
                    if (list.get(i).getStartMs() < p.getStartMs() + p.getDurationMs()) {
                        throw new ApiException(HttpStatus.CONFLICT, "That edit would make clips overlap on " + t.getName() + ", so nothing was changed");
                    }
                }
            }
            for (TimelineClip c : clips) {
                if (c.getStartMs() < 0) throw ApiException.badRequest("A clip would start before 0s");
                Effect e = fx.get(c.getId());
                if (e != null) { e.setStartMs(c.getStartMs()); e.setEndMs(c.getStartMs() + c.getDurationMs()); effectRepo.save(e); }
            }
            clipRepo.saveAll(clips);
        }

        // ---- helpers ----
        TimelineClip cutAt(TimelineClip c, long at) {
            long offset = at - c.getStartMs();
            TimelineClip right = place(c.getTrack(), c.getVideo(), at, c.getDurationMs() - offset,
                    c.getVideo() != null ? c.getSourceInMs() + offset : 0);
            copyEffect(c, right);
            c.setDurationMs(offset);
            return right;
        }

        void shiftIn(TimelineClip c, long by) {
            c.setStartMs(c.getStartMs() + by);
            c.setDurationMs(c.getDurationMs() - by);
            if (c.getVideo() != null) c.setSourceInMs(c.getSourceInMs() + by);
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

        void copyEffect(TimelineClip from, TimelineClip to) {
            Effect e = fx.get(from.getId());
            if (e == null) return;
            Effect copy = new Effect();
            copy.setProject(e.getProject());
            copy.setClip(to);
            copy.setEffectType(e.getEffectType());
            copy.setParameters(e.getParameters());
            effectRepo.save(copy);
            fx.put(to.getId(), copy);
        }

        void remove(TimelineClip c) {
            Effect e = fx.remove(c.getId());
            if (e != null) effectRepo.delete(e);
            clips.remove(c);
            clipRepo.delete(c);
        }

        List<TimelineClip> on(TimelineTrack t) {
            return clips.stream().filter(c -> c.getTrack().getId().equals(t.getId()))
                    .sorted(Comparator.comparingLong(TimelineClip::getStartMs)).toList();
        }

        long end(TimelineTrack t) {
            return on(t).stream().mapToLong(c -> c.getStartMs() + c.getDurationMs()).max().orElse(0);
        }

        TimelineTrack track(String name) {
            return tracks.stream().filter(t -> t.getName().equalsIgnoreCase(name.trim())).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("Unknown track " + name));
        }

        TimelineClip clip(JsonNode a) {
            return clipById(a.path("clip").asText());
        }

        TimelineClip clipById(String alias) {
            UUID id = aliases.clips().get(alias);
            return clips.stream().filter(c -> c.getId().equals(id)).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("Clip " + alias + " is not on the timeline"));
        }

        Video video(String alias) {
            UUID id = aliases.media().get(alias);
            if (id == null) throw ApiException.badRequest("Unknown media " + alias);
            return videoRepo.findById(id).orElseThrow(() -> ApiException.notFound("Media"));
        }

        boolean isFire(TimelineClip c) {
            Effect e = fx.get(c.getId());
            return e != null && EffectNames.FIRE.equals(e.getEffectType());
        }

        String name(TimelineClip c) {
            return c.getVideo() != null ? c.getVideo().getOriginalFilename() : "Fire Overlay";
        }
    }

    private Map<UUID, Effect> effectsByClip(UUID projectId) {
        Map<UUID, Effect> m = new HashMap<>();
        effectRepo.findByProject_IdOrderByStartMsAsc(projectId).forEach(e -> { if (e.getClip() != null) m.put(e.getClip().getId(), e); });
        return m;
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

    private static long ms(JsonNode a, String field, long fallback) {
        return a.hasNonNull(field) ? Math.round(a.path(field).asDouble() * 1000) : fallback;
    }

    private static double clamp(double v) {
        if (v < 0) throw ApiException.badRequest("Invalid opacity");
        return Math.min(1, v);
    }

    private static String params(double opacity) {
        return "{\"opacity\":" + opacity + "}";
    }

    private double opacity(Effect e) {
        try {
            return mapper.readTree(e.getParameters()).path("opacity").asDouble(1.0);
        } catch (Exception ex) {
            return 1.0;
        }
    }

    private static String secs(long ms) {
        return String.format(Locale.ROOT, "%.1fs", ms / 1000.0);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
