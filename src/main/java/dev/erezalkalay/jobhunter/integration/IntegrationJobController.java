package dev.erezalkalay.jobhunter.integration;

import dev.erezalkalay.jobhunter.board.BoardService;
import dev.erezalkalay.jobhunter.common.exception.FieldValidationException;
import dev.erezalkalay.jobhunter.job.Job;
import dev.erezalkalay.jobhunter.jobmatch.ImportedMatch;
import jakarta.validation.Valid;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Bearer-token access to the token owner's jobs (Board tickets). The owner is
 * always the token's user: no request names a user, and another user's job id
 * is answered exactly like a missing one (404 {@code JOB_NOT_FOUND}).
 *
 * <ul>
 * <li>POST /jobs: the SAME "add job and track" operation the Board's Add Job
 * button uses ({@link BoardService#addAndTrackJob}). Jobs created here get
 * source "External AI"; an optional already-calculated fit result is stored as
 * a JobMatch attributed to External AI (no AI provider is called).</li>
 * <li>GET /jobs: the owner's tickets across every status (id, company, title,
 * country, city, work model and status only), optionally filtered by company,
 * country, city and status, paged.</li>
 * <li>PATCH /jobs/{id}: changes only the given country, city, work model
 * and/or status of one ticket ({@link BoardService#updateTicketForCurrentUser});
 * any other field is refused, and it never creates a job.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/integrations")
public class IntegrationJobController {

    public record AddJobResponse(
            boolean created, Long applicationId, Long jobId, String title, String companyName, String statusCode, String statusLabel,
            Integer importedFitScore) {
    }

    /** A page of tickets; {@code page} is 1-based. */
    public record TicketsResponse(List<IntegrationTicketResponse> jobs, int page, int pageSize, int totalJobs, int totalPages) {
    }

    static final int DEFAULT_PAGE_SIZE = 50;
    static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> LIST_PARAMETERS = Set.of("company", "country", "city", "status", "page", "pageSize");

    private final BoardService boardService;

    public IntegrationJobController(BoardService boardService) {
        this.boardService = boardService;
    }

    @GetMapping("/jobs")
    public TicketsResponse getJobs(
            @RequestParam MultiValueMap<String, String> parameters,
            @RequestParam(required = false) String company,
            @RequestParam(required = false) String country,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "" + DEFAULT_PAGE_SIZE) int pageSize) {
        Map<String, String> errors = new LinkedHashMap<>();
        // Unsupported (e.g. the former includeDescription) or repeated parameters are refused, never ignored.
        parameters.forEach((name, values) -> {
            if (!LIST_PARAMETERS.contains(name)) {
                errors.put(name, "is not a supported parameter (only company, country, city, status, page and pageSize)");
            } else if (values.size() > 1) {
                errors.put(name, "must be given at most once");
            }
        });
        if (page < 1) {
            errors.putIfAbsent("page", "must be 1 or more");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            errors.putIfAbsent("pageSize", "must be between 1 and " + MAX_PAGE_SIZE);
        }
        if (!errors.isEmpty()) {
            throw new FieldValidationException(errors);
        }
        BoardService.TicketPage result = boardService.searchTickets(
                new BoardService.TicketFilter(company, country, city, status), page, pageSize);
        return new TicketsResponse(result.tickets().stream().map(IntegrationTicketResponse::from).toList(),
                result.page(), result.pageSize(), result.totalTickets(), result.totalPages());
    }

    /**
     * Answers {@code {"id": <job id>, <each provided field>: <its stored value>}}
     * (a cleared field as null), never the whole ticket.
     */
    @PatchMapping("/jobs/{id}")
    public Map<String, Object> updateJob(@PathVariable Long id, @RequestBody(required = false) JsonNode body) {
        BoardService.TicketUpdateResult result = boardService.updateTicketForCurrentUser(id, IntegrationTicketUpdateParser.parse(body));
        Map<String, Object> confirmation = new LinkedHashMap<>();
        confirmation.put("id", result.jobId());
        confirmation.putAll(result.updated());
        return confirmation;
    }

    @PostMapping("/jobs")
    public ResponseEntity<AddJobResponse> addJob(@Valid @RequestBody IntegrationAddJobRequest request) {
        // Validated before anything is written, so a bad evaluation never leaves a half-added job.
        ImportedMatch imported = request.toImportedMatch();
        BoardService.AddJobResult result = boardService.addAndTrackJob(request.toJobRequest(), Job.SOURCE_EXTERNAL_AI, imported);
        var application = result.application();
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(new AddJobResponse(
                        result.created(),
                        application.getId(),
                        application.getJob().getId(),
                        application.getJob().getTitle(),
                        application.getJob().getCompany() == null ? null : application.getJob().getCompany().getName(),
                        application.getStatus().getCode(),
                        application.getStatus().getLabel(),
                        result.importedMatch() == null ? null : result.importedMatch().getMatchScore().intValue()));
    }
}
