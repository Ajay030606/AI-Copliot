package com.copilot.video.timeline;

import com.copilot.video.common.ApiException;
import com.copilot.video.media.Video;
import com.copilot.video.media.VideoRepository;
import com.copilot.video.project.Project;
import com.copilot.video.project.ProjectRepository;
import com.copilot.video.timeline.TimelineDtos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TimelineService {
    private final ProjectRepository projects;
    private final TimelineTrackRepository tracks;
    private final TimelineClipRepository clips;
    private final VideoRepository videos;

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
        Map<UUID, List<ClipResponse>> byTrack = clips.findByTrack_Project_IdOrderByStartMsAsc(projectId).stream()
                .map(TimelineService::toClip)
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
        TimelineTrack track = tracks.findByIdAndProject_Id(req.trackId(), projectId)
                .orElseThrow(() -> ApiException.notFound("Track"));
        ensureUnlocked(track);
        Video video = videos.findByIdAndProject_Id(req.videoId(), projectId)
                .orElseThrow(() -> ApiException.notFound("Media"));
        ensureCompatible(track, video);
        if (video.getDurationMs() == null || video.getDurationMs() <= 0) {
            throw ApiException.badRequest("Media duration is unknown; it cannot be placed on the timeline yet");
        }
        TimelineClip clip = new TimelineClip();
        clip.setTrack(track);
        clip.setVideo(video);
        clip.setStartMs(req.startMs() != null ? req.startMs() : clips.findTrackEndMs(track.getId()));
        clip.setDurationMs(video.getDurationMs());
        clip.setSourceInMs(0);
        return toClip(clips.save(clip));
    }

    @Transactional
    public void deleteClip(UUID projectId, UUID clipId, UUID userId) {
        owned(projectId, userId);
        TimelineClip clip = clips.findByIdAndTrack_Project_Id(clipId, projectId)
                .orElseThrow(() -> ApiException.notFound("Clip"));
        ensureUnlocked(clip.getTrack());
        clips.delete(clip);
    }

    @Transactional
    public TrackResponse updateTrack(UUID projectId, UUID trackId, UUID userId, UpdateTrackRequest req) {
        owned(projectId, userId);
        TimelineTrack t = tracks.findByIdAndProject_Id(trackId, projectId)
                .orElseThrow(() -> ApiException.notFound("Track"));
        if (req.muted() != null) t.setMuted(req.muted());
        if (req.locked() != null) t.setLocked(req.locked());
        tracks.save(t);
        return new TrackResponse(t.getId(), t.getName(), t.getTrackType(), t.getPosition(), t.isMuted(), t.isLocked(), List.of());
    }

    private void owned(UUID projectId, UUID userId) {
        projects.findByIdAndOwner_Id(projectId, userId).orElseThrow(() -> ApiException.notFound("Project"));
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

    private static ClipResponse toClip(TimelineClip c) {
        Video v = c.getVideo();
        return new ClipResponse(c.getId(), c.getTrack().getId(), v != null ? v.getId() : null,
                v != null ? v.getOriginalFilename() : null, c.getStartMs(), c.getDurationMs(), c.getSourceInMs());
    }
}
