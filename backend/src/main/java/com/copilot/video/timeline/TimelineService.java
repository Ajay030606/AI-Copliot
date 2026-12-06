package com.copilot.video.timeline;

import com.copilot.video.common.ApiException;
import com.copilot.video.effect.Effect;
import com.copilot.video.effect.EffectRepository;
import com.copilot.video.history.HistoryService;
import com.copilot.video.history.TimelineState;
import com.copilot.video.media.Video;
import com.copilot.video.media.VideoRepository;
import com.copilot.video.project.Project;
import com.copilot.video.project.ProjectRepository;
import com.copilot.video.timeline.TimelineDtos.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TimelineService {
    public static final long MIN_CLIP_MS = 100;

    private final ProjectRepository projects;
    private final TimelineTrackRepository tracks;
    private final TimelineClipRepository clips;
    private final VideoRepository videos;
    private final EffectRepository effects;
    private final HistoryService history;
    private final ObjectMapper mapper;

    private record DefaultTrack(String name, String label, TrackType type) {}

    private static final List<DefaultTrack> DEFAULT_TRACKS = List.of(
            new DefaultTrack("T1", "Text & Captions", TrackType.TEXT),
            new DefaultTrack("V3", "Effects & Overlays", TrackType.OVERLAY),
            new DefaultTrack("V2", "Secondary Video", TrackType.VIDEO),
            new DefaultTrack("V1", "Main Video", TrackType.VIDEO),
            new DefaultTrack("A1", "Original Audio", TrackType.AUDIO),
            new DefaultTrack("A2", "Background Music", TrackType.AUDIO),
            new DefaultTrack("A3", "Sound Effects", TrackType.AUDIO));

    public void createDefaultTracks(Project project) {
        for (int i = 0; i < DEFAULT_TRACKS.size(); i++) {
            TimelineTrack t = new TimelineTrack();
            t.setProject(project);
            t.setName(DEFAULT_TRACKS.get(i).name());
            t.setLabel(DEFAULT_TRACKS.get(i).label());
            t.setTrackType(DEFAULT_TRACKS.get(i).type());
            t.setPosition(i);
            tracks.save(t);
        }
    }

    @Transactional(readOnly = true)
    public TimelineResponse getTimeline(UUID projectId, UUID userId) {
        owned(projectId, userId);
        Map<UUID, List<Effect>> effectByClip = effectsByClip(projectId);
        Map<UUID, List<ClipResponse>> byTrack = clips.findByTrack_Project_IdOrderByStartMsAsc(projectId).stream()
                .map(c -> toClip(c, effectByClip.getOrDefault(c.getId(), List.of())))
                .collect(Collectors.groupingBy(ClipResponse::trackId));
        List<TrackResponse> trackList = tracks.findByProject_IdOrderByPositionAsc(projectId).stream()
                .map(t -> new TrackResponse(t.getId(), t.getName(), t.getLabel(), t.getTrackType(), t.getPosition(), t.isMuted(),
                        t.isLocked(), byTrack.getOrDefault(t.getId(), List.of())))
                .toList();
        long duration = byTrack.values().stream().flatMap(List::stream)
                .mapToLong(c -> c.startMs() + c.durationMs()).max().orElse(0);
        return new TimelineResponse(projectId, duration, trackList);
    }

    @Transactional
    public ClipResponse addClip(UUID projectId, UUID userId, AddClipRequest req) {
        owned(projectId, userId);
        TimelineTrack track = track(projectId, req.trackId());
        ensureUnlocked(track);
        Video video = videos.findByIdAndProject_Id(req.videoId(), projectId)
                .orElseThrow(() -> ApiException.notFound("Media"));
        ensureCompatible(track, video);
        if (video.getDurationMs() == null || video.getDurationMs() <= 0) {
            throw ApiException.badRequest("Media duration is unknown; it cannot be placed on the timeline yet");
        }
        TimelineState before = history.capture(projectId);
        long start = req.startMs() != null ? req.startMs() : clips.findTrackEndMs(track.getId());
        ensureNoOverlap(track, null, start, video.getDurationMs());
        TimelineClip clip = new TimelineClip();
        clip.setTrack(track);
        clip.setVideo(video);
        clip.setStartMs(start);
        clip.setDurationMs(video.getDurationMs());
        clip.setSourceInMs(0);
        clip = clips.save(clip);
        history.record(projectId, "Add clip " + video.getOriginalFilename(), before);
        return toClip(clip, List.of());
    }

    @Transactional
    public ClipResponse updateClip(UUID projectId, UUID clipId, UUID userId, UpdateClipRequest req) {
        owned(projectId, userId);
        TimelineClip clip = clips.findByIdAndTrack_Project_Id(clipId, projectId).orElseThrow(() -> ApiException.notFound("Clip"));
        ensureUnlocked(clip.getTrack());
        TimelineTrack target = req.trackId() != null ? track(projectId, req.trackId()) : clip.getTrack();
        ensureUnlocked(target);
        long start = req.startMs() != null ? req.startMs() : clip.getStartMs();
        long duration = req.durationMs() != null ? req.durationMs() : clip.getDurationMs();
        long sourceIn = req.sourceInMs() != null ? req.sourceInMs() : clip.getSourceInMs();
        if (duration < MIN_CLIP_MS) throw ApiException.badRequest("Clip must be at least " + MIN_CLIP_MS + " ms long");
        Video video = clip.getVideo();
        if (video != null) {
            ensureCompatible(target, video);
            if (video.getDurationMs() != null && sourceIn + Math.round(duration * clip.getSpeed()) > video.getDurationMs() + 5) {
                throw ApiException.badRequest("Trim exceeds the source media length");
            }
        } else if (target.getTrackType() != clip.getTrack().getTrackType()) {
            throw ApiException.badRequest(clip.getTrack().getTrackType() == TrackType.TEXT
                    ? "Text clips stay on the text track" : "Effect clips stay on the overlay track");
        }
        TimelineState before = history.capture(projectId);
        ensureNoOverlap(target, clip.getId(), start, duration);
        boolean moved = start != clip.getStartMs() || !target.getId().equals(clip.getTrack().getId());
        clip.setTrack(target);
        clip.setStartMs(start);
        clip.setDurationMs(duration);
        clip.setSourceInMs(sourceIn);
        clips.save(clip);
        List<Effect> attached = effectsOf(projectId, clip.getId());
        for (Effect effect : attached) {
            effect.setStartMs(start);
            effect.setEndMs(start + duration);
            effects.save(effect);
        }
        history.record(projectId, (moved && req.durationMs() == null ? "Move " : "Trim ") + clipName(clip, attached), before);
        return toClip(clip, attached);
    }

    @Transactional
    public List<ClipResponse> splitClip(UUID projectId, UUID clipId, UUID userId, long atMs) {
        owned(projectId, userId);
        TimelineClip clip = clips.findByIdAndTrack_Project_Id(clipId, projectId).orElseThrow(() -> ApiException.notFound("Clip"));
        ensureUnlocked(clip.getTrack());
        long offset = atMs - clip.getStartMs();
        if (offset < MIN_CLIP_MS || clip.getDurationMs() - offset < MIN_CLIP_MS) {
            throw ApiException.badRequest("The split point must be inside the clip, at least " + MIN_CLIP_MS + " ms from either edge");
        }
        TimelineState before = history.capture(projectId);
        List<Effect> attached = effectsOf(projectId, clip.getId());
        TimelineClip right = new TimelineClip();
        right.setTrack(clip.getTrack());
        right.setVideo(clip.getVideo());
        right.setStartMs(atMs);
        right.setDurationMs(clip.getDurationMs() - offset);
        right.setSpeed(clip.getSpeed());
        right.setReversed(clip.isReversed());
        right.setVolume(clip.getVolume());
        right.setSourceInMs(clip.getVideo() != null ? clip.getSourceInMs() + Math.round(offset * clip.getSpeed()) : 0);
        right = clips.save(right);
        clip.setDurationMs(offset);
        clips.save(clip);
        List<Effect> rightEffects = new ArrayList<>();
        for (Effect effect : new ArrayList<>(attached)) {
            String type = effect.getEffectType();
            boolean tail = EffectNames.FADE_OUT.equals(type) || EffectNames.AUDIO_FADE_OUT.equals(type);
            boolean head = EffectNames.FADE_IN.equals(type) || EffectNames.AUDIO_FADE_IN.equals(type)
                    || EffectNames.DISSOLVE.equals(type) || EffectNames.GLITCH_TRANSITION.equals(type);
            if (tail) { effect.setClip(right); effects.save(effect); attached.remove(effect); rightEffects.add(effect); continue; }
            effect.setEndMs(atMs);
            effects.save(effect);
            if (head) continue;
            Effect copy = new Effect();
            copy.setProject(effect.getProject());
            copy.setClip(right);
            copy.setEffectType(type);
            copy.setParameters(effect.getParameters());
            copy.setStartMs(atMs);
            copy.setEndMs(atMs + right.getDurationMs());
            rightEffects.add(effects.save(copy));
        }
        history.record(projectId, "Split " + clipName(clip, attached), before);
        return List.of(toClip(clip, attached), toClip(right, rightEffects));
    }

    /** Replaces the whole clip layout in one validated, undoable step (effects stay attached by clip id). */
    @Transactional
    public TimelineResponse saveState(UUID projectId, UUID userId, SaveTimelineRequest req) {
        owned(projectId, userId);
        Map<UUID, TimelineTrack> trackMap = tracks.findByProject_IdOrderByPositionAsc(projectId).stream()
                .collect(Collectors.toMap(TimelineTrack::getId, t -> t));
        Map<UUID, Video> videoMap = videos.findByProject_IdOrderByCreatedAtDesc(projectId).stream()
                .collect(Collectors.toMap(Video::getId, v -> v));
        TimelineState before = history.capture(projectId);
        Map<UUID, TrackType> typeOfTrack = trackMap.values().stream().collect(Collectors.toMap(TimelineTrack::getId, TimelineTrack::getTrackType));
        Map<UUID, TimelineState.ClipState> existing = before.clips().stream()
                .collect(Collectors.toMap(TimelineState.ClipState::id, c -> c));
        List<TimelineState.ClipState> next = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (ClipState c : req.clips()) {
            TimelineTrack t = Optional.ofNullable(trackMap.get(c.trackId())).orElseThrow(() -> ApiException.notFound("Track"));
            if (c.durationMs() < MIN_CLIP_MS) throw ApiException.badRequest("Clips must be at least " + MIN_CLIP_MS + " ms long");
            TimelineState.ClipState old = c.id() != null ? existing.get(c.id()) : null;
            UUID id = old != null && seen.add(c.id()) ? c.id() : UUID.randomUUID();
            if (c.videoId() != null) {
                Video v = Optional.ofNullable(videoMap.get(c.videoId())).orElseThrow(() -> ApiException.notFound("Media"));
                ensureCompatible(t, v);
                double speed = old != null ? old.speedOr1() : 1.0;
                if (v.getDurationMs() != null && c.sourceInMs() + Math.round(c.durationMs() * speed) > v.getDurationMs() + 5) {
                    throw ApiException.badRequest("A clip exceeds the length of " + v.getOriginalFilename());
                }
            } else if (old == null || old.effects().isEmpty() || t.getTrackType() != typeOfTrack.get(old.trackId())) {
                throw ApiException.badRequest("Clips without media must be existing effect or text clips on their own track type");
            }
            List<TimelineState.EffectState> fx = old == null || !id.equals(c.id()) ? List.of() : old.effects().stream()
                    .map(e -> new TimelineState.EffectState(e.id(), e.type(), e.parameters(), c.startMs(), c.startMs() + c.durationMs())).toList();
            next.add(new TimelineState.ClipState(id, t.getId(), c.videoId(), c.startMs(), c.durationMs(), c.sourceInMs(), fx,
                    old != null ? old.speedOr1() : 1.0, old != null && old.reversedOrFalse(), old != null ? old.volumeOr1() : 1.0));
        }
        for (TimelineTrack t : trackMap.values()) {
            List<TimelineState.ClipState> onTrack = next.stream().filter(c -> c.trackId().equals(t.getId()))
                    .sorted(Comparator.comparingLong(TimelineState.ClipState::startMs)).toList();
            for (int i = 1; i < onTrack.size(); i++) {
                if (onTrack.get(i).startMs() < onTrack.get(i - 1).startMs() + onTrack.get(i - 1).durationMs()) {
                    throw new ApiException(HttpStatus.CONFLICT, "Clips overlap on " + t.getName());
                }
            }
            if (t.isLocked()) {
                Set<TimelineState.ClipState> was = before.clips().stream().filter(c -> c.trackId().equals(t.getId())).collect(Collectors.toSet());
                if (!was.equals(new HashSet<>(onTrack))) throw new ApiException(HttpStatus.CONFLICT, "Track " + t.getName() + " is locked");
            }
        }
        history.restore(projectId, new TimelineState(before.tracks(), next));
        history.record(projectId, "Save timeline", before);
        return getTimeline(projectId, userId);
    }

    private List<Effect> effectsOf(UUID projectId, UUID clipId) {
        return new ArrayList<>(effects.findByProject_IdOrderByStartMsAsc(projectId).stream()
                .filter(e -> e.getClip() != null && e.getClip().getId().equals(clipId)).toList());
    }

    private Map<UUID, List<Effect>> effectsByClip(UUID projectId) {
        return effects.findByProject_IdOrderByStartMsAsc(projectId).stream().filter(e -> e.getClip() != null)
                .collect(Collectors.groupingBy(e -> e.getClip().getId()));
    }

    @Transactional
    public void deleteClip(UUID projectId, UUID clipId, UUID userId) {
        owned(projectId, userId);
        TimelineClip clip = clips.findByIdAndTrack_Project_Id(clipId, projectId)
                .orElseThrow(() -> ApiException.notFound("Clip"));
        ensureUnlocked(clip.getTrack());
        TimelineState before = history.capture(projectId);
        String name = clipName(clip, effectsOf(projectId, clipId));
        effects.deleteAll(effects.findByProject_IdOrderByStartMsAsc(projectId).stream()
                .filter(e -> e.getClip() != null && e.getClip().getId().equals(clipId)).toList());
        clips.delete(clip);
        history.record(projectId, "Delete " + name, before);
    }

    @Transactional
    public TrackResponse updateTrack(UUID projectId, UUID trackId, UUID userId, UpdateTrackRequest req) {
        owned(projectId, userId);
        TimelineTrack t = track(projectId, trackId);
        TimelineState before = history.capture(projectId);
        if (req.muted() != null) t.setMuted(req.muted());
        if (req.locked() != null) t.setLocked(req.locked());
        tracks.save(t);
        String label = req.locked() != null ? (t.isLocked() ? "Lock " : "Unlock ") : (t.isMuted() ? "Mute " : "Unmute ");
        history.record(projectId, label + t.getName(), before);
        return new TrackResponse(t.getId(), t.getName(), t.getLabel(), t.getTrackType(), t.getPosition(), t.isMuted(), t.isLocked(), List.of());
    }

    private TimelineTrack track(UUID projectId, UUID trackId) {
        return tracks.findByIdAndProject_Id(trackId, projectId).orElseThrow(() -> ApiException.notFound("Track"));
    }

    private void owned(UUID projectId, UUID userId) {
        projects.findByIdAndOwner_Id(projectId, userId).orElseThrow(() -> ApiException.notFound("Project"));
    }

    private void ensureNoOverlap(TimelineTrack track, UUID ignoreId, long start, long duration) {
        long end = start + duration;
        boolean overlaps = clips.findByTrack_Project_IdOrderByStartMsAsc(track.getProject().getId()).stream()
                .filter(c -> c.getTrack().getId().equals(track.getId()) && !c.getId().equals(ignoreId))
                .anyMatch(c -> start < c.getStartMs() + c.getDurationMs() && c.getStartMs() < end);
        if (overlaps) throw new ApiException(HttpStatus.CONFLICT, "That would overlap another clip on " + track.getName());
    }

    private static void ensureCompatible(TimelineTrack track, Video video) {
        boolean isVideo = video.getContentType().startsWith("video/");
        switch (track.getTrackType()) {
            case TEXT -> throw ApiException.badRequest("Text tracks cannot hold media clips");
            case VIDEO, OVERLAY -> { if (!isVideo) throw ApiException.badRequest("Track " + track.getName() + " only accepts video"); }
            case AUDIO -> { }
        }
    }

    private static void ensureUnlocked(TimelineTrack track) {
        if (track.isLocked()) throw new ApiException(HttpStatus.CONFLICT, "Track " + track.getName() + " is locked");
    }

    private com.fasterxml.jackson.databind.JsonNode params(Effect e) {
        try {
            return mapper.readTree(e.getParameters());
        } catch (Exception ex) {
            return mapper.createObjectNode();
        }
    }

    /** The effect that defines a media-less clip (overlay, adjustment or text). */
    private static Effect primary(TimelineClip c, List<Effect> fx) {
        return c.getVideo() != null || fx.isEmpty() ? null : fx.get(0);
    }

    private static String clipName(TimelineClip c, List<Effect> fx) {
        Effect p = primary(c, fx);
        return c.getVideo() != null ? c.getVideo().getOriginalFilename() : p != null ? EffectNames.label(p.getEffectType()) : "clip";
    }

    private ClipResponse toClip(TimelineClip c, List<Effect> fx) {
        Video v = c.getVideo();
        Effect p = primary(c, fx);
        String name = v != null ? v.getOriginalFilename() : p == null ? null
                : EffectNames.TEXT.equals(p.getEffectType()) ? params(p).path("text").asText("Text") : EffectNames.label(p.getEffectType());
        Double opacity = p != null ? params(p).path("opacity").asDouble(1.0) : null;
        List<EffectView> views = fx.stream().map(e -> new EffectView(e.getId(), e.getEffectType(), EffectNames.kind(e.getEffectType()),
                EffectNames.label(e.getEffectType()), params(e), e.getStartMs(), e.getEndMs())).toList();
        return new ClipResponse(c.getId(), c.getTrack().getProject().getId(), c.getTrack().getId(), v != null ? v.getId() : null,
                name, c.getStartMs(), c.getDurationMs(), c.getSourceInMs(), c.getSourceInMs() + c.sourceSpanMs(), c.getTrack().getPosition(),
                p != null ? p.getEffectType() : null, opacity, c.getSpeed(), c.isReversed(), c.getVolume(), views);
    }
}
