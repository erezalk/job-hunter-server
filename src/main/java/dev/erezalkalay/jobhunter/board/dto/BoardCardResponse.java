package dev.erezalkalay.jobhunter.board.dto;

import dev.erezalkalay.jobhunter.application.Application;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Lean projection for the Board: one card per Application. Deliberately
 * omits the job description and other large/detail-only fields, which are
 * loaded on demand by the ticket drawer via GET /api/jobs/{id}.
 */
public record BoardCardResponse(
        Long applicationId,
        Long jobId,
        String companyName,
        String title,
        String country,
        String city,
        String workModel,
        BigDecimal fitScore,
        String statusCode,
        boolean starred,
        long stageCount,
        Instant discoveredAt,
        Instant createdAt
) {

    public static BoardCardResponse from(Application application, BigDecimal fitScore, long stageCount) {
        var job = application.getJob();
        return new BoardCardResponse(
                application.getId(),
                job.getId(),
                job.getCompany() != null ? job.getCompany().getName() : null,
                job.getTitle(),
                job.getCountry(),
                job.getCity(),
                job.getWorkModel(),
                fitScore,
                application.getStatus().getCode(),
                application.isStarred(),
                stageCount,
                job.getDiscoveredAt(),
                application.getCreatedAt()
        );
    }
}
