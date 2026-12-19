package com.quiz.analytics;

import com.quiz.analytics.HealthDtos.Alert;
import com.quiz.analytics.HealthDtos.Devices;
import com.quiz.analytics.HealthDtos.Difficulties;
import com.quiz.analytics.HealthDtos.Funnels;
import com.quiz.analytics.HealthDtos.Overview;
import com.quiz.analytics.HealthDtos.Speed;
import com.quiz.analytics.HealthDtos.Visits;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

/** B42: Admin → System health. Counts and timings only. */
@RestController
@RequestMapping("/admin/health")
@PreAuthorize("hasRole('ADMIN')")
public class SystemHealthController {

    private final HealthQueries queries;
    private final VisitQueries visits;
    private final Clock clock;

    SystemHealthController(HealthQueries queries, VisitQueries visits, Clock clock) {
        this.queries = queries;
        this.visits = visits;
        this.clock = clock;
    }

    @GetMapping("/overview")
    public Overview overview() {
        return queries.overview(clock.instant());
    }

    @GetMapping("/funnels")
    public Funnels funnels(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                           @RequestParam(required = false) String courseId,
                           @RequestParam(required = false) String lectureSessionId,
                           @RequestParam(required = false) String device,
                           @RequestParam(required = false) Boolean installed) {
        return queries.funnels(filter(from, to, courseId, lectureSessionId, device, installed));
    }

    @GetMapping("/difficulties")
    public Difficulties difficulties(@RequestParam(required = false) String from,
                                     @RequestParam(required = false) String to,
                                     @RequestParam(required = false) String courseId,
                                     @RequestParam(required = false) String lectureSessionId,
                                     @RequestParam(required = false) String device,
                                     @RequestParam(required = false) Boolean installed) {
        return queries.difficulties(filter(from, to, courseId, lectureSessionId, device, installed));
    }

    @GetMapping("/speed")
    public Speed speed(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                       @RequestParam(required = false) String courseId,
                       @RequestParam(required = false) String lectureSessionId,
                       @RequestParam(required = false) String device,
                       @RequestParam(required = false) Boolean installed) {
        return queries.speed(filter(from, to, courseId, lectureSessionId, device, installed));
    }

    @GetMapping("/devices")
    public Devices devices(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                           @RequestParam(required = false) String courseId,
                           @RequestParam(required = false) String lectureSessionId,
                           @RequestParam(required = false) String device,
                           @RequestParam(required = false) Boolean installed) {
        return queries.devices(filter(from, to, courseId, lectureSessionId, device, installed));
    }

    /** B54. No course or lecture filter: screen views carry neither. */
    @GetMapping("/visits")
    public Visits visits(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                         @RequestParam(required = false) String device,
                         @RequestParam(required = false) Boolean installed) {
        return visits.visits(filter(from, to, null, null, device, installed), clock.instant());
    }

    @GetMapping("/alerts")
    public List<Alert> alerts() {
        return queries.alerts(clock.instant());
    }

    private HealthFilter filter(String from, String to, String courseId, String lectureSessionId, String device,
                                Boolean installed) {
        return HealthFilter.parse(from, to, courseId, lectureSessionId, device, installed,
                LocalDate.now(clock.withZone(ZoneOffset.UTC)));
    }
}
