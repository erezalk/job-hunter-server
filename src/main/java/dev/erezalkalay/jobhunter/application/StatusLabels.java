package dev.erezalkalay.jobhunter.application;

import java.util.Map;

/**
 * The names one user sees for the application statuses: their custom name
 * where they set one, otherwise the status's default label. Resolved once per
 * request (see {@link StatusLabelService#forCurrentUser()}) and handed to the
 * DTOs that render a status label.
 */
public final class StatusLabels {

    private final Map<String, String> customByCode;

    StatusLabels(Map<String, String> customByCode) {
        this.customByCode = Map.copyOf(customByCode);
    }

    public String labelOf(ApplicationStatus status) {
        return customByCode.getOrDefault(status.getCode(), status.getLabel());
    }
}
