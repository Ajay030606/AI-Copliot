package com.copilot.video.version;

import com.copilot.video.common.ApiException;
import com.copilot.video.project.Project;
import com.copilot.video.project.ProjectService;
import com.copilot.video.security.AuthUser;
import com.copilot.video.timeline.TimelineService;
import com.copilot.video.user.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/projects/{projectId}/versions")
@RequiredArgsConstructor
public class VersionController {
    private final ProjectVersionRepository versions;
    private final ProjectService projects;
    private final TimelineService timeline;
    private final UserRepository users;
    private final ObjectMapper mapper;

    public record SaveRequest(@Size(max = 255) String note) {}

    public record VersionResponse(UUID id, int versionNumber, String note, OffsetDateTime createdAt) {}

    @GetMapping
    @Transactional(readOnly = true)
    public List<VersionResponse> list(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        return versions.findByProject_IdOrderByVersionNumberDesc(projectId).stream().map(VersionController::toResponse).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public VersionResponse save(@PathVariable UUID projectId, @RequestBody(required = false) SaveRequest req,
                                @AuthenticationPrincipal AuthUser user) {
        Project p = projects.getOwned(projectId, user.id());
        ProjectVersion v = new ProjectVersion();
        v.setProject(p);
        v.setCreatedBy(users.getReferenceById(user.id()));
        v.setVersionNumber(versions.findLatestNumber(projectId) + 1);
        v.setNote(req != null ? req.note() : null);
        v.setSnapshot(snapshot(p, user));
        return toResponse(versions.save(v));
    }

    private String snapshot(Project p, AuthUser user) {
        Map<String, Object> data = Map.of(
                "project", Map.of("id", p.getId(), "name", p.getName(), "width", p.getWidth(),
                        "height", p.getHeight(), "frameRate", p.getFrameRate()),
                "timeline", timeline.getTimeline(p.getId(), user.id()));
        try {
            return mapper.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not serialize project snapshot");
        }
    }

    private static VersionResponse toResponse(ProjectVersion v) {
        return new VersionResponse(v.getId(), v.getVersionNumber(), v.getNote(), v.getCreatedAt());
    }
}
