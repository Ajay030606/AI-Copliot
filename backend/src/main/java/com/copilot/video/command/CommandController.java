package com.copilot.video.command;

import com.copilot.video.ai.CommandInterpreter;
import com.copilot.video.ai.CommandInterpreter.Outcome;
import com.copilot.video.common.ApiException;
import com.copilot.video.project.Project;
import com.copilot.video.project.ProjectService;
import com.copilot.video.security.AuthUser;
import com.copilot.video.user.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/projects/{projectId}/commands")
@RequiredArgsConstructor
public class CommandController {
    private final EditingCommandRepository commands;
    private final ProjectService projects;
    private final UserRepository users;
    private final CommandInterpreter interpreter;
    private final ObjectMapper mapper;

    public record CommandRequest(@NotBlank @Size(max = 2000) String text, UUID selectedClipId, @Size(max = 40) String model) {}

    public record ProposedOperation(String operation, String description) {}

    public record CommandResponse(UUID id, String text, CommandStatus status, String statusMessage, OffsetDateTime createdAt,
                                  String engine, List<ProposedOperation> operations, JsonNode proposal, Map<String, List<String>> targets) {}

    @GetMapping
    @Transactional(readOnly = true)
    public List<CommandResponse> list(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        return commands.findByProject_IdOrderByCreatedAtAsc(projectId).stream().map(this::toResponse).toList();
    }

    /** Interprets the command and returns a validated proposal; nothing changes on the timeline until it is approved. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CommandResponse create(@PathVariable UUID projectId, @Valid @RequestBody CommandRequest req,
                                  @AuthenticationPrincipal AuthUser user) {
        Project project = projects.getOwned(projectId, user.id());
        String text = req.text().trim();
        List<UUID> lastClips = new ArrayList<>(), lastEffects = new ArrayList<>();
        commands.findByProject_IdOrderByCreatedAtAsc(projectId).stream()
                .filter(c -> c.getStatus() == CommandStatus.APPLIED && c.getProposal() != null)
                .reduce((a, b) -> b).ifPresent(c -> {
                    JsonNode t = read(c.getProposal()).path("targets");
                    t.path("clips").forEach(n -> lastClips.add(UUID.fromString(n.asText())));
                    t.path("effects").forEach(n -> lastEffects.add(UUID.fromString(n.asText())));
                });
        Outcome outcome = interpreter.propose(projectId, text, req.selectedClipId(), req.model(), lastClips, lastEffects);
        EditingCommand c = new EditingCommand();
        c.setProject(project);
        c.setUser(users.getReferenceById(user.id()));
        c.setCommandText(text);
        c.setStatus(outcome.status());
        c.setStatusMessage(outcome.message());
        c.setInterpretation(outcome.interpretation());
        c.setProposal(outcome.proposal());
        c.setEngine(outcome.engine() != null && outcome.engine().length() > 40 ? outcome.engine().substring(0, 40) : outcome.engine());
        return toResponse(commands.save(c));
    }

    /** User approval: re-validates against the current timeline and applies the proposal as one undoable step. */
    @PostMapping("/{commandId}/approve")
    public CommandResponse approve(@PathVariable UUID projectId, @PathVariable UUID commandId, @AuthenticationPrincipal AuthUser user) {
        EditingCommand c = pending(projectId, commandId, user);
        String label = "AI: " + (c.getCommandText().length() > 60 ? c.getCommandText().substring(0, 60) + "…" : c.getCommandText());
        try {
            ObjectNode applied = interpreter.approve(projectId, c.getProposal(), label);
            c.setProposal(applied.toString());
            c.setStatus(CommandStatus.APPLIED);
            List<String> done = new ArrayList<>();
            applied.path("descriptions").forEach(n -> done.add(n.asText()));
            c.setStatusMessage(String.join("; ", done) + ".");
        } catch (ApiException e) {
            c.setStatus(CommandStatus.FAILED);
            c.setStatusMessage("Not applied — " + e.getMessage() + ". The timeline was left unchanged.");
        }
        return toResponse(commands.save(c));
    }

    @PostMapping("/{commandId}/reject")
    public CommandResponse reject(@PathVariable UUID projectId, @PathVariable UUID commandId, @AuthenticationPrincipal AuthUser user) {
        EditingCommand c = pending(projectId, commandId, user);
        c.setStatus(CommandStatus.REJECTED);
        c.setStatusMessage("Proposal discarded — the timeline was not changed.");
        return toResponse(commands.save(c));
    }

    private EditingCommand pending(UUID projectId, UUID commandId, AuthUser user) {
        projects.getOwned(projectId, user.id());
        EditingCommand c = commands.findById(commandId).filter(x -> x.getProject().getId().equals(projectId))
                .orElseThrow(() -> ApiException.notFound("Command"));
        if (c.getStatus() != CommandStatus.PROPOSED) throw new ApiException(HttpStatus.CONFLICT, "This command is not awaiting approval");
        return c;
    }

    private JsonNode read(String json) {
        try {
            return json == null ? mapper.createObjectNode() : mapper.readTree(json);
        } catch (Exception e) {
            return mapper.createObjectNode();
        }
    }

    private CommandResponse toResponse(EditingCommand c) {
        JsonNode p = read(c.getProposal());
        List<ProposedOperation> ops = new ArrayList<>();
        JsonNode list = p.path("operations"), desc = p.path("descriptions");
        for (int i = 0; i < list.size(); i++) ops.add(new ProposedOperation(list.get(i).path("operation").asText(), desc.path(i).asText(null)));
        Map<String, List<String>> targets = new LinkedHashMap<>();
        for (String k : List.of("clips", "effects")) {
            List<String> ids = new ArrayList<>();
            p.path("targets").path(k).forEach(n -> ids.add(n.asText()));
            targets.put(k, ids);
        }
        return new CommandResponse(c.getId(), c.getCommandText(), c.getStatus(), c.getStatusMessage(), c.getCreatedAt(), c.getEngine(),
                ops, p.path("operations").isMissingNode() ? null : p.path("operations"), targets);
    }
}
