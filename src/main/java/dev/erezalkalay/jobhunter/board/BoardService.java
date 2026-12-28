package dev.erezalkalay.jobhunter.board;

import dev.erezalkalay.jobhunter.application.Application;
import dev.erezalkalay.jobhunter.application.ApplicationRepository;
import dev.erezalkalay.jobhunter.application.ApplicationService;
import dev.erezalkalay.jobhunter.application.ApplicationStatus;
import dev.erezalkalay.jobhunter.application.ApplicationStatusRepository;
import dev.erezalkalay.jobhunter.application.dto.ApplicationStageRequest;
import dev.erezalkalay.jobhunter.auth.CurrentUserProvider;
import dev.erezalkalay.jobhunter.board.dto.BoardCardResponse;
import dev.erezalkalay.jobhunter.common.exception.FieldValidationException;
import dev.erezalkalay.jobhunter.common.exception.ResourceNotFoundException;
import dev.erezalkalay.jobhunter.job.Job;
import dev.erezalkalay.jobhunter.job.JobService;
import dev.erezalkalay.jobhunter.job.dto.JobRequest;
import dev.erezalkalay.jobhunter.jobmatch.ImportedMatch;
import dev.erezalkalay.jobhunter.jobmatch.JobMatch;
import dev.erezalkalay.jobhunter.jobmatch.JobMatchRepository;
import dev.erezalkalay.jobhunter.jobmatch.JobMatchService;
import dev.erezalkalay.jobhunter.user.User;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Transactional(readOnly = true)
public class BoardService {

    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusRepository statusRepository;
    private final ApplicationService applicationService;
    private final JobService jobService;
    private final JobMatchRepository jobMatchRepository;
    private final JobMatchService jobMatchService;
    private final CurrentUserProvider currentUserProvider;
    private final TransactionTemplate transactionTemplate;

    public BoardService(
            ApplicationRepository applicationRepository,
            ApplicationStatusRepository statusRepository,
            ApplicationService applicationService,
            JobService jobService,
            JobMatchRepository jobMatchRepository,
            JobMatchService jobMatchService,
            CurrentUserProvider currentUserProvider,
            PlatformTransactionManager transactionManager
    ) {
        this.applicationRepository = applicationRepository;
        this.statusRepository = statusRepository;
        this.applicationService = applicationService;
        this.jobService = jobService;
        this.jobMatchRepository = jobMatchRepository;
        this.jobMatchService = jobMatchService;
        this.currentUserProvider = currentUserProvider;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public List<BoardCardResponse> loadBoard() {
        User user = currentUserProvider.getCurrentUser();
        List<Application> applications = applicationRepository.findAllByUserIdOrderByBoardPositionAscIdDesc(user.getId());

        List<Long> jobIds = applications.stream().map(a -> a.getJob().getId()).toList();
        Map<Long, BigDecimal> fitScoresByJobId = jobMatchRepository.findAllByUserIdAndJobIdIn(user.getId(), jobIds).stream()
                .collect(Collectors.toMap(m -> m.getJob().getId(), JobMatch::getMatchScore, (a, b) -> a));

        Map<Long, Long> stageCounts = applicationService.getStageCounts();

        return applications.stream()
                .map(application -> BoardCardResponse.from(application, fitScoresByJobId.get(application.getJob().getId()),
                        stageCounts.getOrDefault(application.getId(), 0L)))
                .toList();
    }

    /** Code of the 404 answered when a job id is not one of the current user's jobs (integration API). */
    public static final String JOB_NOT_FOUND = "JOB_NOT_FOUND";

    /**
     * Optional ticket filters; null means "no restriction". Company, country
     * and city match the job's value exactly, ignoring case and whitespace
     * runs (the Board filters' identity); an empty string matches tickets
     * whose value is empty. Status is a status code.
     */
    public record TicketFilter(String company, String country, String city, String status) {
    }

    /** One page (1-based) of the matching tickets, ordered by job id (oldest first). */
    public record TicketPage(List<Application> tickets, int page, int pageSize, int totalTickets) {

        public int totalPages() {
            return (totalTickets + pageSize - 1) / pageSize;
        }
    }

    /**
     * The current user's tickets, across every status (hidden columns, Low
     * Match, Rejected and Archived included), filtered and paged. Read-only;
     * other users' tickets are never read. An unknown status code is a field
     * error, not an empty result.
     */
    public TicketPage searchTickets(TicketFilter filter, int page, int pageSize) {
        User user = currentUserProvider.getCurrentUser();
        String status = null;
        if (filter.status() != null) {
            status = statusCode(filter.status());
            if (status == null) {
                throw new FieldValidationException("status", unknownStatus(filter.status()));
            }
        }
        String wantedStatus = status;
        List<Application> matching = applicationRepository.findAllByUserIdOrderByCreatedAtDesc(user.getId()).stream()
                .filter(application -> wantedStatus == null || wantedStatus.equals(application.getStatus().getCode()))
                .filter(application -> matches(filter.company(), application.getJob().getCompany() == null
                        ? null : application.getJob().getCompany().getName()))
                .filter(application -> matches(filter.country(), application.getJob().getCountry()))
                .filter(application -> matches(filter.city(), application.getJob().getCity()))
                .sorted(Comparator.comparing((Application application) -> application.getJob().getId()))
                .toList();
        int from = (int) Math.min((long) (page - 1) * pageSize, matching.size());
        return new TicketPage(matching.subList(from, Math.min(from + pageSize, matching.size())), page, pageSize, matching.size());
    }

    /**
     * The fields an update changed, as now stored (cleared ones as null), in
     * the order country, city, workModel, status; only the fields provided.
     */
    public record TicketUpdateResult(Long jobId, Map<String, String> updated) {
    }

    /**
     * Changes only the given country, city, work model and/or status of one of
     * the current user's tickets, identified by its job id; nothing is ever
     * created (an unknown or another user's id is 404 {@code JOB_NOT_FOUND}).
     *
     * <p>Everything is validated before anything is written, and the whole
     * update runs in one transaction, so an invalid field changes nothing.
     * Country and city are trimmed (blank clears them, at most 255
     * characters). A work model must be one of {@link Job#WORK_MODELS}
     * (ignoring case; stored in that spelling) or cleared. A status must be a
     * known status code (ignoring case) and cannot be cleared; it changes
     * exactly like moving the ticket on the Board (status history entry,
     * applied date on the first move to CV_SENT, top of the new column; the
     * same status is a no-op). No other job, ticket, stage, match or company
     * value is read, rewritten or normalized.
     */
    @Transactional
    public TicketUpdateResult updateTicketForCurrentUser(Long jobId, TicketUpdate update) {
        Map<String, String> errors = new LinkedHashMap<>();
        Optional<String> country = place("country", update.country(), errors);
        Optional<String> city = place("city", update.city(), errors);
        Optional<String> workModel = null;
        if (update.workModel() != null) {
            String raw = update.workModel().map(String::trim).filter(value -> !value.isEmpty()).orElse(null);
            String known = raw == null ? null : Job.WORK_MODELS.stream().filter(model -> model.equalsIgnoreCase(raw)).findFirst().orElse(null);
            if (raw != null && known == null) {
                errors.put("workModel", "must be one of " + Job.WORK_MODELS + " (or null to clear it)");
            }
            workModel = Optional.ofNullable(known);
        }
        String status = null;
        if (update.status() != null) {
            if (update.status().isEmpty() || update.status().get().isBlank()) {
                errors.put("status", "cannot be cleared; " + unknownStatus(null));
            } else {
                status = statusCode(update.status().get());
                if (status == null) {
                    errors.put("status", unknownStatus(update.status().get()));
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new FieldValidationException(errors);
        }

        Application application = ticketOfJob(jobId);
        Job job = jobService.updateCountryCityWorkModel(application.getJob(), country, city, workModel);
        if (status != null) {
            application = applicationService.changeStatus(application.getId(), status, null);
        }

        Map<String, String> updated = new LinkedHashMap<>();
        if (country != null) {
            updated.put("country", job.getCountry());
        }
        if (city != null) {
            updated.put("city", job.getCity());
        }
        if (workModel != null) {
            updated.put("workModel", job.getWorkModel());
        }
        if (status != null) {
            updated.put("status", application.getStatus().getCode());
        }
        return new TicketUpdateResult(job.getId(), updated);
    }

    /** The ticket the stages were requested for, and which of them were added or already there. */
    public record TicketStagesResult(Job job, ApplicationService.StagesAdded stages) {
    }

    /**
     * Adds interview stages to one of the current user's tickets, identified by
     * its job id (an unknown or another user's id is 404 {@code JOB_NOT_FOUND}).
     * Only ever adds: see {@link ApplicationService#addStagesSkippingDuplicates}.
     */
    @Transactional
    public TicketStagesResult addStagesForCurrentUser(Long jobId, List<ApplicationStageRequest> stages) {
        Application application = ticketOfJob(jobId);
        return new TicketStagesResult(application.getJob(),
                applicationService.addStagesSkippingDuplicates(application.getId(), stages));
    }

    private Application ticketOfJob(Long jobId) {
        return applicationRepository.findByJobIdAndUserId(jobId, currentUserProvider.getCurrentUser().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Job with id " + jobId + " not found", JOB_NOT_FOUND));
    }

    // A provided country/city: trimmed, blank = cleared, at most 255 characters.
    private static Optional<String> place(String field, Optional<String> value, Map<String, String> errors) {
        if (value == null) {
            return null;
        }
        String trimmed = value.map(String::trim).filter(text -> !text.isEmpty()).orElse(null);
        if (trimmed != null && trimmed.length() > 255) {
            errors.put(field, "size must be between 0 and 255");
        }
        return Optional.ofNullable(trimmed);
    }

    // The known status code for a case-insensitive input, or null.
    private String statusCode(String raw) {
        String code = raw.trim().toUpperCase(Locale.ROOT);
        return !code.isEmpty() && statusRepository.existsById(code) ? code : null;
    }

    private String unknownStatus(String raw) {
        List<String> codes = statusRepository.findAllByOrderBySortOrderAsc().stream().map(ApplicationStatus::getCode).toList();
        return raw == null ? "must be one of " + codes : "unknown status \"" + raw + "\" (one of " + codes + ")";
    }

    private static boolean matches(String wanted, String value) {
        return wanted == null || JobService.normalizeKeyPart(wanted).equals(JobService.normalizeKeyPart(value));
    }

    /** {@code importedMatch} is non-null only when an external evaluation was actually stored by this call. */
    public record AddJobResult(Application application, boolean created, JobMatch importedMatch) {

        public AddJobResult(Application application, boolean created) {
            this(application, created, null);
        }
    }

    /**
     * "Add job and track" as one user-level operation: finds the current
     * user's own job (deduplicated on normalized company + title within their
     * jobs only) or creates it together with its Application in NEW.
     * {@code created} is false when the job was already on the user's Board.
     * Other users' jobs are never looked at, so the same company + title can be
     * tracked independently by every user. If a concurrent request of the same
     * user wins the race to insert the same job or company, the unique index
     * rejects ours and the retry in a fresh transaction finds theirs.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AddJobResult addAndTrackJob(JobRequest request) {
        return addAndTrackJob(request, Job.SOURCE_MANUAL, null);
    }

    /**
     * Same operation for a caller that assigns the job's source itself and may
     * carry an already-calculated external evaluation (MCP). The source only
     * applies to a newly created job. The evaluation (if any) is stored in the
     * same transaction as the job and application, but only for a ticket this
     * call actually created and only when the user has no match for the job
     * yet — a duplicate never creates or overwrites a match. No AI provider is
     * called and the Application keeps its initial status whatever the score.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AddJobResult addAndTrackJob(JobRequest request, String source, ImportedMatch importedMatch) {
        try {
            return transactionTemplate.execute(status -> addAndTrack(request, source, importedMatch));
        } catch (DataIntegrityViolationException raced) {
            return transactionTemplate.execute(status -> addAndTrack(request, source, importedMatch));
        }
    }

    private AddJobResult addAndTrack(JobRequest request, String source, ImportedMatch importedMatch) {
        User user = currentUserProvider.getCurrentUser();
        Job job = jobService.findOrCreateJob(user, request, source, null);
        // Every job has exactly one Application, so an existing job is already on the Board.
        return applicationRepository.findByJobIdAndUserId(job.getId(), user.getId())
                .map(existing -> new AddJobResult(existing, false))
                .orElseGet(() -> {
                    Application application = applicationService.trackNewJob(job);
                    JobMatch imported = importedMatch == null ? null
                            : jobMatchService.importExternalMatch(job, importedMatch).orElse(null);
                    return new AddJobResult(application, true, imported);
                });
    }
}
