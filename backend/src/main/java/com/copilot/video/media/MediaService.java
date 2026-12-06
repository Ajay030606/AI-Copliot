package com.copilot.video.media;

import com.copilot.video.common.ApiException;
import com.copilot.video.project.Project;
import com.copilot.video.project.ProjectService;
import com.copilot.video.render.FfmpegService;
import com.copilot.video.security.JwtService;
import com.copilot.video.timeline.TimelineClipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MediaService {
    /** Accepted extensions and the content type stored for each. */
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("mp4", "video/mp4"), Map.entry("m4v", "video/mp4"), Map.entry("mov", "video/quicktime"),
            Map.entry("webm", "video/webm"), Map.entry("mp3", "audio/mpeg"), Map.entry("wav", "audio/wav"),
            Map.entry("m4a", "audio/mp4"), Map.entry("aac", "audio/aac"), Map.entry("ogg", "audio/ogg"));

    private final VideoRepository videos;
    private final ProjectService projects;
    private final StorageService storage;
    private final JwtService jwt;
    private final TimelineClipRepository clips;
    private final FfmpegService ffmpeg;

    public record MediaResponse(UUID id, UUID projectId, String originalFilename, String contentType, long sizeBytes,
                                Long durationMs, Integer width, Integer height, String videoCodec, String status,
                                boolean hasThumbnail, OffsetDateTime createdAt) {}

    public record StreamUrlResponse(String url, String thumbnailUrl) {}

    @Transactional(readOnly = true)
    public List<MediaResponse> list(UUID projectId, UUID userId) {
        projects.getOwned(projectId, userId);
        return videos.findByProject_IdOrderByCreatedAtDesc(projectId).stream().map(MediaService::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public MediaResponse get(UUID projectId, UUID mediaId, UUID userId) {
        projects.getOwned(projectId, userId);
        return toResponse(videos.findByIdAndProject_Id(mediaId, projectId).orElseThrow(() -> ApiException.notFound("Media")));
    }

    /** Not transactional: probing/thumbnailing large files must not hold a DB connection. */
    public MediaResponse upload(UUID projectId, UUID userId, MultipartFile file) {
        Project project = projects.getOwned(projectId, userId);
        if (file == null || file.isEmpty()) throw ApiException.badRequest("File is empty");
        String name = sanitize(file.getOriginalFilename());
        String type = TYPES.get(extension(name));
        if (type == null) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Unsupported file type. Use MP4, MOV or WebM video, or MP3, WAV, M4A, AAC or OGG audio");
        }
        String key = storage.store(file);
        Path path = storage.resolve(key);
        FfmpegService.Probe probe = ffmpeg.probe(path);
        if (probe == null || (type.startsWith("video/") && !probe.hasVideo())) {
            storage.delete(key);
            throw ApiException.badRequest(name + " could not be read as " + (type.startsWith("video/") ? "a video" : "audio") + " file");
        }
        Video v = new Video();
        v.setProject(project);
        v.setOriginalFilename(name);
        v.setStorageKey(key);
        v.setContentType(type);
        v.setSizeBytes(file.getSize());
        v.setDurationMs(probe.durationMs());
        v.setWidth(probe.width());
        v.setHeight(probe.height());
        v.setVideoCodec(probe.videoCodec());
        if (probe.hasVideo()) {
            String thumbKey = key + ".jpg";
            if (ffmpeg.thumbnail(path, storage.resolve(thumbKey), probe.durationMs())) v.setThumbnailKey(thumbKey);
        }
        v.setStatus("READY");
        return toResponse(videos.save(v));
    }

    /** Fills in codec/thumbnail for media uploaded before server-side probing existed. */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void backfillLegacyMedia() {
        Thread.ofVirtual().start(() -> {
            for (Video v : videos.findAll()) {
                if (v.getVideoCodec() != null || v.getThumbnailKey() != null || !v.getContentType().startsWith("video/")) continue;
                Path path = storage.resolve(v.getStorageKey());
                FfmpegService.Probe probe = ffmpeg.probe(path);
                if (probe == null) continue;
                v.setVideoCodec(probe.videoCodec());
                if (v.getDurationMs() == null) v.setDurationMs(probe.durationMs());
                if (v.getWidth() == null) { v.setWidth(probe.width()); v.setHeight(probe.height()); }
                String thumbKey = v.getStorageKey() + ".jpg";
                if (ffmpeg.thumbnail(path, storage.resolve(thumbKey), probe.durationMs())) v.setThumbnailKey(thumbKey);
                videos.save(v);
            }
        });
    }

    @Transactional
    public void delete(UUID projectId, UUID mediaId, UUID userId) {
        projects.getOwned(projectId, userId);
        Video v = videos.findByIdAndProject_Id(mediaId, projectId).orElseThrow(() -> ApiException.notFound("Media"));
        if (clips.existsByVideo_IdAndTrack_LockedTrue(mediaId)) {
            throw new ApiException(HttpStatus.CONFLICT, "Media is used on a locked track; unlock it before removing the media");
        }
        videos.delete(v);
        videos.flush();
        storage.delete(v.getStorageKey());
        if (v.getThumbnailKey() != null) storage.delete(v.getThumbnailKey());
    }

    @Transactional(readOnly = true)
    public StreamUrlResponse streamUrl(UUID projectId, UUID mediaId, UUID userId) {
        projects.getOwned(projectId, userId);
        Video v = videos.findByIdAndProject_Id(mediaId, projectId).orElseThrow(() -> ApiException.notFound("Media"));
        String st = jwt.createStreamToken(userId, mediaId);
        return new StreamUrlResponse("/api/media/" + mediaId + "/stream?st=" + st,
                v.getThumbnailKey() != null ? "/api/media/" + mediaId + "/thumbnail?st=" + st : null);
    }

    @Transactional(readOnly = true)
    public Video getForStream(UUID mediaId, String streamToken) {
        if (streamToken == null || !jwt.isValidStreamToken(streamToken, mediaId)) throw ApiException.notFound("Media");
        return videos.findById(mediaId).orElseThrow(() -> ApiException.notFound("Media"));
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String sanitize(String name) {
        if (name == null || name.isBlank()) return "untitled";
        String clean = name.replaceAll("[\\\\/\\r\\n]", "_").trim();
        return clean.length() > 255 ? clean.substring(0, 255) : clean;
    }

    static MediaResponse toResponse(Video v) {
        return new MediaResponse(v.getId(), v.getProject().getId(), v.getOriginalFilename(), v.getContentType(),
                v.getSizeBytes(), v.getDurationMs(), v.getWidth(), v.getHeight(), v.getVideoCodec(), v.getStatus(),
                v.getThumbnailKey() != null, v.getCreatedAt());
    }
}
