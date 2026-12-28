package dev.erezalkalay.jobhunter.integration;

import dev.erezalkalay.jobhunter.application.dto.ApplicationStageRequest;
import dev.erezalkalay.jobhunter.board.BoardService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bearer-token creation of interview stages on one of the token owner's
 * tickets, identified by its job id (as listed by GET /jobs). Each stage has
 * the same fields and rules as one added in the ticket itself. Add-only: there
 * is no way here to read, change or delete a stage, or to change the ticket.
 * Another user's job id is answered like a missing one (404 {@code JOB_NOT_FOUND}).
 */
@RestController
@RequestMapping("/api/integrations")
public class IntegrationStageController {

    static final int MAX_STAGES = 20;

    public record AddStagesRequest(
            @NotEmpty @Size(max = MAX_STAGES) List<@NotNull @Valid ApplicationStageRequest> stages) {
    }

    public record AddedStage(String name, Instant scheduledAt) {
    }

    /** {@code existingScheduledAt} is the start of the stage already on the ticket (null when it has none). */
    public record SkippedStage(String name, Instant scheduledAt, Instant existingScheduledAt) {
    }

    /** Company and title let the client confirm it hit the intended ticket; nothing else of it is returned. */
    public record AddStagesResponse(Long id, String company, String title, List<AddedStage> added, List<SkippedStage> skipped) {
    }

    private final BoardService boardService;

    public IntegrationStageController(BoardService boardService) {
        this.boardService = boardService;
    }

    /** 201 when at least one stage was added, 200 when every one was already on the ticket. */
    @PostMapping("/jobs/{id}/stages")
    public ResponseEntity<AddStagesResponse> addStages(@PathVariable Long id, @Valid @RequestBody AddStagesRequest request) {
        BoardService.TicketStagesResult result = boardService.addStagesForCurrentUser(id, request.stages());
        var job = result.job();
        List<AddedStage> added = result.stages().added().stream()
                .map(stage -> new AddedStage(stage.getName(), stage.getScheduledAt()))
                .toList();
        List<SkippedStage> skipped = result.stages().skipped().stream()
                .map(stage -> new SkippedStage(stage.requested().name(), stage.requested().scheduledAt(), stage.existing().getScheduledAt()))
                .toList();
        return ResponseEntity.status(added.isEmpty() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(new AddStagesResponse(job.getId(), job.getCompany() == null ? null : job.getCompany().getName(), job.getTitle(),
                        added, skipped));
    }
}
