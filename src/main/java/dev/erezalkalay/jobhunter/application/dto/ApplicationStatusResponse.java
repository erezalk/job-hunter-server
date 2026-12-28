package dev.erezalkalay.jobhunter.application.dto;

import dev.erezalkalay.jobhunter.application.ApplicationStatus;
import dev.erezalkalay.jobhunter.application.StatusLabels;

/**
 * An application status as one user sees it: {@code label} is their custom
 * column name if they set one, otherwise {@code defaultLabel}.
 */
public record ApplicationStatusResponse(String code, String label, String defaultLabel, Integer sortOrder, boolean terminal) {

    public static ApplicationStatusResponse from(ApplicationStatus status, StatusLabels labels) {
        return new ApplicationStatusResponse(
                status.getCode(), labels.labelOf(status), status.getLabel(), status.getSortOrder(), status.isTerminal());
    }
}
