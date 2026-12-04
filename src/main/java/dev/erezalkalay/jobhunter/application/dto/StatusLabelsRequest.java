package dev.erezalkalay.jobhunter.application.dto;

import jakarta.validation.constraints.NotNull;
import java.util.Map;

/**
 * Body of {@code PUT /api/application-statuses/labels}: the complete set of
 * custom column names by status code. A status that is absent, blank or set to
 * its default label shows the default.
 */
public record StatusLabelsRequest(@NotNull Map<String, String> labels) {
}
