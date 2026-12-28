package dev.erezalkalay.jobhunter.calendar;

/** One of the user's applications in Interview Process, with its company. */
public record CalendarApplicationRow(Long applicationId, Long companyId, String company) {
}
