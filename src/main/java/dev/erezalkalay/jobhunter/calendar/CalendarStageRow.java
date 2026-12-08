package dev.erezalkalay.jobhunter.calendar;

import java.time.Instant;

/** One stage of the user's application, with what the calendar shows about its job, company and ticket. */
public record CalendarStageRow(
        Long applicationId,
        Long stageId,
        Long companyId,
        String company,
        String jobTitle,
        String statusCode,
        String stageName,
        Instant scheduledAt,
        Instant scheduledEndAt,
        String interviewerNames,
        String notes,
        String outcome
) {
}
