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

    private record DefaultTrack(String name, TrackType type) {}

    private static final List<DefaultTrack> DEFAULT_TRACKS = List.of(
            new DefaultTrack("T1", TrackType.TEXT),
            new DefaultTrack("V2", TrackType.OVERLAY),
            new DefaultTrack("V1", TrackType.VIDEO),
            new DefaultTrack("A1", TrackType.AUDIO),
            new DefaultTrack("A2", TrackType.AUDIO));

    public void createDefaultTracks(Project project) {
        for (int i = 0; i < DEFAULT_TRACKS.size(); i++) {
            TimelineTrack t = new TimelineTrack();
            t.setProject(project);
            t.setName(DEFAULT_TRACKS.get(i).name());
            t.setTrackType(DEFAULT_TRACKS.get(i).type());
            t.setPosition(i);
            tracks.save(t);
        }
    }

    @Transactional(readOnly = true)
    public TimelineResponse getTimeline(UUID projectId, UUID userId) {
        owned(projectId, userId);
        Map<UUID, Effect> effectByClip = effects.findByProject_IdOrderByStartMsAsc(projectId).stream()
                .filter(e -> e.getClip() != null)
                .collect(Collectors.toMap(e -> e.getClip().getId(), e -> e, (a, b) -> a));
        Map<UUID, List<ClipResponse>> byTrack = clips.findByTrack_Project_IdOrderByStartMsAsc(projectId).stream()
                .map(c -> toClip(c, effectByClip.get(c.getId())))
                .collect(Collectors.groupingBy(ClipResponse::trackId));
        List<TrackResponse> trackList = tracks.findByProject_IdOrderByPositionAsc(projectId).stream()
                .map(t -> new TrackResponse(t.getId(), t.getName(), t.getTrackType(), t.getPosition(), t.isMuted(),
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
        return toClip(clip, null);
    }

    /** Places a generated-effect clip (no source media) on the overlay track. */
    @Transactional
    public ClipResponse addEffectClip(UUID projectId, String effectType, long startMs, long durationMs, double opacity, String label) {
        TimelineTrack track = tracks.findByProject_IdOrderByPositionAsc(projectId).stream()
                .filter(t -> t.getTrackType() == TrackType.OVERLAY).findFirst()
                .orElseThrow(() -> ApiException.notFound("Overlay track"));
        ensureUnlocked(track);
        if (durationMs < MIN_CLIP_MS) throw ApiException.badRequest("Effect is too short");
        TimelineState before = history.capture(projectId);
        ensureNoOverlap(track, null, startMs, durationMs);
        TimelineClip clip = new TimelineClip();
        clip.setTrack(track);
        clip.setStartMs(startMs);
        clip.setDurationMs(durationMs);
        clip.setSourceInMs(0);
        clip = clips.save(clip);
        Effect e = new Effect();
        e.setProject(track.getProject());
        e.setClip(clip);
        e.setEffectType(effectType);
        e.setParameters(params(opacity));
        e.setStartMs(startMs);
        e.setEndMs(startMs + durationMs);
        effects.save(e);
        history.record(projectId, label, before);
        return toClip(clip, e);
    }

    /** Sets opacity on all effect clips of a type; returns how many were changed. */
    @Transactional
    public int setEffectOpacity(UUID projectId, String effectType, double opacity, String label) {
        tracks.findByProject_IdOrderByPositionAsc(projectId).stream()
                .filter(t -> t.getTrackType() == TrackType.OVERLAY).forEach(TimelineService::ensureUnlocked);
        TimelineState before = history.capture(projectId);
        List<Effect> list = effects.findByProject_IdOrderByStartMsAsc(projectId).stream()
                .filter(e -> e.getEffectType().equals(effectType)).toList();
        list.forEach(e -> e.setParameters(params(opacity)));
        effects.saveAll(list);
        history.record(projectId, label, before);
        return list.size();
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
            if (video.getDurationMs() != null && sourceIn + duration > video.getDurationMs()) {
                throw ApiException.badRequest("Trim exceeds the source media length");
            }
        } else if (target.getTrackType() != TrackType.OVERLAY) {
            throw ApiException.badRequest("Effect clips stay on the overlay track");
        }
        TimelineState before = history.capture(projectId);
        ensureNoOverlap(target, clip.getId(), start, duration);
        boolean moved = start != clip.getStartMs() || !target.getId().equals(clip.getTrack().getId());
        clip.setTrack(target);
        clip.setStartMs(start);
        clip.setDurationMs(duration);
        clip.setSourceInMs(sourceIn);
        clips.save(clip);
        Effect effect = effects.findByProject_IdOrderByStartMsAsc(projectId).stream()
                .filter(e -> e.getClip() != null && e.getClip().getId().equals(clip.getId())).findFirst().orElse(null);
        if (effect != null) {
            effect.setStartMs(start);
            effect.setEndMs(start + duration);
            effects.save(effect);
        }
        history.record(projectId, (moved && req.durationMs() == null ? "Move " : "Trim ") + clipName(clip, effect), before);
        return toClip(clip, effect);
    }

    @Transactional
    public void deleteClip(UUID projectId, UUID clipId, UUID userId) {
        owned(projectId, userId);
        TimelineClip clip = clips.findByIdAndTrack_Project_Id(clipId, projectId)
                .orElseThrow(() -> ApiException.notFound("Clip"));
        ensureUnlocked(clip.getTrack());
        TimelineState before = history.capture(projectId);
        String name = clip.getVideo() != null ? clip.getVideo().getOriginalFilename() : "effect";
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
        return new TrackResponse(t.getId(), t.getName(), t.getTrackType(), t.getPosition(), t.isMuted(), t.isLocked(), List.of());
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

    private String params(double opacity) {
        return "{\"opacity\":" + Math.max(0, Math.min(1, opacity)) + "}";
    }

    private Double opacity(Effect e) {
        try {
            return mapper.readTree(e.getParameters()).path("opacity").asDouble(1.0);
        } catch (Exception ex) {
            return 1.0;
        }
    }

    private static String clipName(TimelineClip c, Effect e) {
        return c.getVideo() != null ? c.getVideo().getOriginalFilename() : e != null ? e.getEffectType() : "clip";
    }

    private ClipResponse toClip(TimelineClip c, Effect e) {
        Video v = c.getVideo();
        return new ClipResponse(c.getId(), c.getTrack().getId(), v != null ? v.getId() : null,
                v != null ? v.getOriginalFilename() : e != null ? EffectNames.label(e.getEffectType()) : null,
                c.getStartMs(), c.getDurationMs(), c.getSourceInMs(),
                e != null ? e.getEffectType() : null, e != null ? opacity(e) : null);
    }
}
