package dev.erezalkalay.jobhunter.application;

import dev.erezalkalay.jobhunter.application.dto.ApplicationStatusResponse;
import dev.erezalkalay.jobhunter.auth.CurrentUserProvider;
import dev.erezalkalay.jobhunter.common.exception.InvalidRequestException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The current user's Board column names (Settings → Board columns). A column
 * is an application status; the user may give it their own display name, but
 * the status code never changes, so moving, filtering and the visible-columns
 * setting are unaffected. Every operation is scoped to the current user.
 */
@Service
@Transactional(readOnly = true)
public class StatusLabelService {

    private final ApplicationStatusRepository statusRepository;
    private final UserStatusLabelRepository repository;
    private final CurrentUserProvider currentUserProvider;

    public StatusLabelService(
            ApplicationStatusRepository statusRepository,
            UserStatusLabelRepository repository,
            CurrentUserProvider currentUserProvider
    ) {
        this.statusRepository = statusRepository;
        this.repository = repository;
        this.currentUserProvider = currentUserProvider;
    }

    /** The names the current user sees, for rendering a status label in any response to them. */
    public StatusLabels forCurrentUser() {
        return new StatusLabels(repository.findAllByUserId(currentUserId()).stream()
                .collect(Collectors.toMap(UserStatusLabel::getStatusCode, UserStatusLabel::getLabel)));
    }

    /** Every status in Board order, each with the current user's name and its default label. */
    public List<ApplicationStatusResponse> listForCurrentUser() {
        StatusLabels labels = forCurrentUser();
        return statusRepository.findAllByOrderBySortOrderAsc().stream()
                .map(status -> ApplicationStatusResponse.from(status, labels))
                .toList();
    }

    /**
     * Replaces all of the current user's custom names. A status whose value is
     * missing, blank or equal to its default label (after trimming) goes back
     * to the default. Rejected as a whole (nothing changes) on an unknown status
     * code, a name over {@value UserStatusLabel#LABEL_MAX_LENGTH} characters,
     * or two columns that would show the same name ignoring case.
     */
    @Transactional
    public List<ApplicationStatusResponse> replaceForCurrentUser(Map<String, String> requested) {
        List<ApplicationStatus> statuses = statusRepository.findAllByOrderBySortOrderAsc();
        Map<String, String> custom = validate(statuses, requested == null ? Map.of() : requested);

        Long userId = currentUserId();
        Map<String, UserStatusLabel> existing = repository.findAllByUserId(userId).stream()
                .collect(Collectors.toMap(UserStatusLabel::getStatusCode, Function.identity()));
        for (ApplicationStatus status : statuses) {
            String name = custom.get(status.getCode());
            UserStatusLabel current = existing.get(status.getCode());
            if (name == null) {
                if (current != null) {
                    repository.delete(current);
                }
            } else if (current == null) {
                repository.save(new UserStatusLabel(userId, status.getCode(), name));
            } else {
                current.rename(name);
            }
        }
        repository.flush();
        return listForCurrentUser();
    }

    /** The custom names to store, by status code; statuses showing their default are absent. */
    private static Map<String, String> validate(List<ApplicationStatus> statuses, Map<String, String> requested) {
        Map<String, ApplicationStatus> byCode = statuses.stream()
                .collect(Collectors.toMap(ApplicationStatus::getCode, Function.identity()));
        TreeSet<String> unknown = new TreeSet<>(requested.keySet());
        unknown.removeAll(byCode.keySet());
        if (!unknown.isEmpty()) {
            throw new InvalidRequestException("Unknown application status code: " + String.join(", ", unknown));
        }

        Map<String, String> custom = new LinkedHashMap<>();
        Map<String, ApplicationStatus> byDisplayedName = new HashMap<>();
        for (ApplicationStatus status : statuses) {
            String value = requested.get(status.getCode());
            String name = value == null ? "" : value.strip();
            if (name.codePointCount(0, name.length()) > UserStatusLabel.LABEL_MAX_LENGTH) {
                throw new InvalidRequestException("Column name for " + status.getCode() + " must be at most "
                        + UserStatusLabel.LABEL_MAX_LENGTH + " characters");
            }
            boolean isCustom = !name.isEmpty() && !name.equals(status.getLabel());
            if (isCustom) {
                custom.put(status.getCode(), name);
            }
            String displayed = isCustom ? name : status.getLabel();
            ApplicationStatus clash = byDisplayedName.putIfAbsent(displayed.toLowerCase(Locale.ROOT), status);
            if (clash != null) {
                throw new InvalidRequestException("Two columns cannot have the same name: \"" + displayed + "\" ("
                        + clash.getCode() + " and " + status.getCode() + ")");
            }
        }
        return custom;
    }

    private Long currentUserId() {
        return currentUserProvider.getCurrentUser().getId();
    }
}
