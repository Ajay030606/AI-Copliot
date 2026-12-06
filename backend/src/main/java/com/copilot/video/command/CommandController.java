package com.copilot.video.command;

import com.copilot.video.ai.CommandInterpreter;
import com.copilot.video.ai.CommandInterpreter.Outcome;
import com.copilot.video.project.Project;
import com.copilot.video.project.ProjectService;
import com.copilot.video.security.AuthUser;
import com.copilot.video.user.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/projects/{projectId}/commands")
@RequiredArgsConstructor
public class CommandController {
    private final EditingCommandRepository commands;
    private final ProjectService projects;
    private final UserRepository users;
    private final CommandInterpreter interpreter;

    public record CommandRequest(@NotBlank @Size(max = 2000) String text) {}

    public record CommandResponse(UUID id, String text, CommandStatus status, String statusMessage, OffsetDateTime createdAt) {}

    @GetMapping
    @Transactional(readOnly = true)
    public List<CommandResponse> list(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        return commands.findByProject_IdOrderByCreatedAtAsc(projectId).stream().map(CommandController::toResponse).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CommandResponse create(@PathVariable UUID projectId, @Valid @RequestBody CommandRequest req,
                                  @AuthenticationPrincipal AuthUser user) {
        Project project = projects.getOwned(projectId, user.id());
        String text = req.text().trim();
        Outcome outcome = interpreter.interpret(projectId, user.id(), text);
        EditingCommand c = new EditingCommand();
        c.setProject(project);
        c.setUser(users.getReferenceById(user.id()));
        c.setCommandText(text);
        c.setStatus(outcome.status());
        c.setStatusMessage(outcome.message());
        c.setInterpretation(outcome.interpretation());
        return toResponse(commands.save(c));
    }

    private static CommandResponse toResponse(EditingCommand c) {
        return new CommandResponse(c.getId(), c.getCommandText(), c.getStatus(), c.getStatusMessage(), c.getCreatedAt());
    }
}
