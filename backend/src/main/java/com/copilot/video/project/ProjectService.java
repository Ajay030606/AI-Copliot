package com.copilot.video.project;

import com.copilot.video.common.ApiException;
import com.copilot.video.config.AppProperties;
import com.copilot.video.media.StorageService;
import com.copilot.video.media.Video;
import com.copilot.video.media.VideoRepository;
import com.copilot.video.render.ExportJob;
import com.copilot.video.render.ExportJobRepository;
import com.copilot.video.project.ProjectDtos.ProjectRequest;
import com.copilot.video.project.ProjectDtos.ProjectResponse;
import com.copilot.video.timeline.TimelineClipRepository;
import com.copilot.video.timeline.TimelineService;
import com.copilot.video.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProjectService {
    private final ProjectRepository projects;
    private final UserRepository users;
    private final VideoRepository videos;
    private final TimelineClipRepository clips;
    private final TimelineService timelineService;
    private final StorageService storage;
    private final ExportJobRepository exportJobs;
    private final AppProperties props;

    public Project getOwned(UUID projectId, UUID userId) {
        return projects.findByIdAndOwner_Id(projectId, userId).orElseThrow(() -> ApiException.notFound("Project"));
    }

    @Transactional(readOnly = true)
    public List<ProjectResponse> list(UUID userId) {
        return projects.findByOwner_IdOrderByUpdatedAtDesc(userId).stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public ProjectResponse get(UUID projectId, UUID userId) {
        return toResponse(getOwned(projectId, userId));
    }

    @Transactional
    public ProjectResponse create(ProjectRequest req, UUID userId) {
        Project p = new Project();
        p.setOwner(users.getReferenceById(userId));
        apply(p, req);
        p = projects.save(p);
        timelineService.createDefaultTracks(p);
        return toResponse(p);
    }

    @Transactional
    public ProjectResponse update(UUID projectId, ProjectRequest req, UUID userId) {
        Project p = getOwned(projectId, userId);
        apply(p, req);
        return toResponse(projects.saveAndFlush(p));
    }

    @Transactional
    public void delete(UUID projectId, UUID userId) {
        Project p = getOwned(projectId, userId);
        if (exportJobs.existsByProject_IdAndStatusIn(projectId, List.of(ExportJob.Status.QUEUED, ExportJob.Status.RUNNING))) {
            throw new ApiException(HttpStatus.CONFLICT, "Wait for the active export to finish before deleting this project");
        }

        List<String> mediaKeys = new ArrayList<>();
        for (Video video : videos.findByProject_IdOrderByCreatedAtDesc(projectId)) {
            mediaKeys.add(video.getStorageKey());
            if (video.getThumbnailKey() != null) mediaKeys.add(video.getThumbnailKey());
        }
        List<String> outputKeys = exportJobs.findByProject_IdOrderByCreatedAtDesc(projectId).stream()
                .map(ExportJob::getOutputKey).filter(key -> key != null && !key.isBlank()).toList();

        projects.deleteDirect(p.getId());
        mediaKeys.forEach(storage::delete);
        outputKeys.forEach(this::deleteExportFile);
    }

    private void deleteExportFile(String key) {
        Path root = Path.of(props.render().exportsDir()).toAbsolutePath().normalize();
        Path file = root.resolve(key).normalize();
        if (!file.startsWith(root)) {
            log.warn("Refusing to delete export outside configured directory: {}", key);
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Could not delete export file {}", key, e);
        }
    }

    private void apply(Project p, ProjectRequest req) {
        p.setName(req.name().trim());
        p.setDescription(req.description());
        p.setWidth(req.width() != null ? req.width() : 1920);
        p.setHeight(req.height() != null ? req.height() : 1080);
        p.setFrameRate(req.frameRate() != null ? req.frameRate() : 30.0);
        if (req.status() != null) p.setStatus(req.status());
    }

    private ProjectResponse toResponse(Project p) {
        return new ProjectResponse(p.getId(), p.getName(), p.getDescription(), p.getWidth(), p.getHeight(),
                p.getFrameRate(), p.getStatus(), videos.countByProject_Id(p.getId()),
                clips.countByTrack_Project_Id(p.getId()), p.getCreatedAt(), p.getUpdatedAt());
    }
}
