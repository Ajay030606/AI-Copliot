package com.copilot.video.history;

import com.copilot.video.history.HistoryService.HistoryStatus;
import com.copilot.video.project.ProjectService;
import com.copilot.video.security.AuthUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/projects/{projectId}/history")
@RequiredArgsConstructor
public class HistoryController {
    private final HistoryService history;
    private final ProjectService projects;

    @GetMapping
    public HistoryStatus status(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        return history.status(projectId);
    }

    @PostMapping("/undo")
    public HistoryStatus undo(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        return history.undo(projectId);
    }

    @PostMapping("/redo")
    public HistoryStatus redo(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        return history.redo(projectId);
    }
}
