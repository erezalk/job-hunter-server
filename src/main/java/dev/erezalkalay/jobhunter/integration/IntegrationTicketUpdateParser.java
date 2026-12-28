package dev.erezalkalay.jobhunter.integration;

import dev.erezalkalay.jobhunter.board.TicketUpdate;
import dev.erezalkalay.jobhunter.common.exception.FieldValidationException;
import dev.erezalkalay.jobhunter.common.exception.InvalidRequestException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Reads the body of PATCH /api/integrations/jobs/{id} into a {@link TicketUpdate}.
 * Only {@code country}, {@code city}, {@code workModel} and {@code status} may be
 * given; any other property (title, company, description, location, notes, …)
 * is refused rather than ignored, and so is a body without any field. A
 * property that is present but {@code null} (or an empty string) asks to clear
 * the field; values must be JSON strings. Value rules (work model and status
 * values, lengths, status not clearable) are checked by
 * {@code BoardService.updateTicketForCurrentUser}, still before any write.
 */
final class IntegrationTicketUpdateParser {

    static final List<String> FIELDS = List.of("country", "city", "workModel", "status");

    private IntegrationTicketUpdateParser() {
    }

    static TicketUpdate parse(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new InvalidRequestException("The request body must be a JSON object with the fields to change");
        }
        Map<String, String> errors = new LinkedHashMap<>();
        Map<String, Optional<String>> values = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> property : body.properties()) {
            String field = property.getKey();
            JsonNode value = property.getValue();
            if (!FIELDS.contains(field)) {
                errors.put(field, "is not an editable field (only country, city, workModel and status can be changed)");
            } else if (value.isNull()) {
                values.put(field, Optional.empty());
            } else if (value.isString()) {
                values.put(field, Optional.of(value.stringValue()));
            } else {
                errors.put(field, "must be a string or null");
            }
        }
        if (!errors.isEmpty()) {
            throw new FieldValidationException(errors);
        }
        TicketUpdate update = new TicketUpdate(values.get("country"), values.get("city"), values.get("workModel"), values.get("status"));
        if (update.isEmpty()) {
            throw new InvalidRequestException("Provide at least one of country, city, workModel and status to change");
        }
        return update;
    }
}
