package dev.erezalkalay.jobhunter.calendar;

import dev.erezalkalay.jobhunter.calendar.dto.CalendarResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The Board's interview calendar popup. */
@RestController
@RequestMapping("/api/calendar")
public class CalendarController {

    private final CalendarService calendarService;

    public CalendarController(CalendarService calendarService) {
        this.calendarService = calendarService;
    }

    /** {@code timezone} is the browser's IANA zone; without it the user's Settings timezone is used. */
    @GetMapping
    public CalendarResponse getCalendar(@RequestParam(required = false) String timezone) {
        return calendarService.forCurrentUser(timezone);
    }
}
