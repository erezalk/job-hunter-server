package dev.erezalkalay.jobhunter.calendar;

import dev.erezalkalay.jobhunter.application.ApplicationStage;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Read-only queries behind the calendar, each one joined query scoped to the
 * owner. Jobs without a company are skipped: the calendar is per company.
 */
public interface CalendarRepository extends Repository<ApplicationStage, Long> {

    // Dated stages in time order (ties by stage id), then undated ones in the order they were added.
    @Query("SELECT new dev.erezalkalay.jobhunter.calendar.CalendarStageRow("
            + "a.id, s.id, c.id, c.name, j.title, a.status.code, s.name, s.scheduledAt, s.scheduledEndAt, "
            + "s.interviewerNames, s.notes, s.outcome) "
            + "FROM ApplicationStage s JOIN s.application a JOIN a.job j JOIN j.company c "
            + "WHERE a.user.id = :userId AND a.status.code IN :statusCodes "
            + "ORDER BY CASE WHEN s.scheduledAt IS NULL THEN 1 ELSE 0 END, s.scheduledAt ASC, s.id ASC")
    List<CalendarStageRow> findStagesForUser(@Param("userId") Long userId, @Param("statusCodes") Collection<String> statusCodes);

    @Query("SELECT new dev.erezalkalay.jobhunter.calendar.CalendarApplicationRow(a.id, c.id, c.name) "
            + "FROM Application a JOIN a.job j JOIN j.company c "
            + "WHERE a.user.id = :userId AND a.status.code = :statusCode ORDER BY a.id")
    List<CalendarApplicationRow> findApplicationsForUser(@Param("userId") Long userId, @Param("statusCode") String statusCode);
}
