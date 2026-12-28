package dev.erezalkalay.jobhunter.board;

import java.util.Optional;

/**
 * A partial update of the only ticket fields the integration API may change.
 * Each component is three-state: Java {@code null} = not provided (keep),
 * {@code Optional.empty()} = clear, a value = set it. Status can be changed
 * but not cleared.
 */
public record TicketUpdate(Optional<String> country, Optional<String> city, Optional<String> workModel, Optional<String> status) {

    public boolean isEmpty() {
        return country == null && city == null && workModel == null && status == null;
    }
}
