package com.copilot.video.media;

import com.copilot.video.common.ApiException;
import com.copilot.video.project.Project;
import com.copilot.video.project.ProjectService;
import com.copilot.video.security.JwtService;
import com.copilot.video.timeline.TimelineClipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MediaService {
    private final VideoRepository videos;
    private final ProjectService projects;
    private final StorageService storage;
    private final JwtService jwt;
    private final TimelineClipRepository clips;

    public record MediaResponse(UUID id, UUID projectId, String originalFilename, String contentType, long sizeBytes,
                                Long durationMs, Integer width, Integer height, OffsetDateTime createdAt) {}

    public record StreamUrlResponse(String url) {}

    @Transactional(readOnly = true)
    public List<MediaResponse> list(UUID projectId, UUID userId) {
        projects.getOwned(projectId, userId);
        return videos.findByProject_IdOrderByCreatedAtDesc(projectId).stream().map(MediaService::toResponse).toList();
    }

    @Transactional
    public MediaResponse upload(UUID projectId, UUID userId, MultipartFile file, Long durationMs, Integer width, Integer height) {
        Project project = projects.getOwned(projectId, userId);
        if (file == null || file.isEmpty()) throw ApiException.badRequest("File is empty");
        String type = file.getContentType();
        if (type == null || !(type.startsWith("video/") || type.startsWith("audio/"))) {
            throw ApiException.badRequest("Only video or audio files are supported");
        }
        if (durationMs != null && durationMs < 0) throw ApiException.badRequest("durationMs must be positive");
        String key = storage.store(file);
        Video v = new Video();
        v.setProject(project);
        v.setOriginalFilename(sanitize(file.getOriginalFilename()));
        v.setStorageKey(key);
        v.setContentType(type);
        v.setSizeBytes(file.getSize());
        v.setDurationMs(durationMs);
        v.setWidth(width);
        v.setHeight(height);
        return toResponse(videos.save(v));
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
    }

    @Transactional(readOnly = true)
    public StreamUrlResponse streamUrl(UUID projectId, UUID mediaId, UUID userId) {
        projects.getOwned(projectId, userId);
        videos.findByIdAndProject_Id(mediaId, projectId).orElseThrow(() -> ApiException.notFound("Media"));
        return new StreamUrlResponse("/api/media/" + mediaId + "/stream?st=" + jwt.createStreamToken(userId, mediaId));
    }

    @Transactional(readOnly = true)
    public Video getForStream(UUID mediaId, String streamToken) {
        if (streamToken == null || !jwt.isValidStreamToken(streamToken, mediaId)) throw ApiException.notFound("Media");
        return videos.findById(mediaId).orElseThrow(() -> ApiException.notFound("Media"));
    }

    private static String sanitize(String name) {
        if (name == null || name.isBlank()) return "untitled";
        String clean = name.replaceAll("[\\\\/\\r\\n]", "_").trim();
        return clean.length() > 255 ? clean.substring(0, 255) : clean;
    }

    static MediaResponse toResponse(Video v) {
        return new MediaResponse(v.getId(), v.getProject().getId(), v.getOriginalFilename(), v.getContentType(),
                v.getSizeBytes(), v.getDurationMs(), v.getWidth(), v.getHeight(), v.getCreatedAt());
    }
}
