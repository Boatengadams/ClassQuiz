package com.quiz.venue;

import com.quiz.common.AuditService.Actor;
import com.quiz.venue.VenueDtos.Venue;
import com.quiz.venue.VenueDtos.VenueInput;
import com.quiz.venue.VenueDtos.VenuePointCheck;
import com.quiz.venue.VenueDtos.VenuePointResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Venues (api/openapi.yaml, tag "Venues"). Lecturers read them to open sessions; only admins change them. */
@RestController
@RequestMapping("/venues")
public class VenueController {

    private final VenueService venues;

    public VenueController(VenueService venues) {
        this.venues = venues;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public List<Venue> list() {
        return venues.list();
    }

    /** "Test a spot" while drawing: would check-in count this point as inside? Stores nothing. */
    @PostMapping("/check-point")
    @PreAuthorize("hasRole('ADMIN')")
    public VenuePointResult checkPoint(@Valid @RequestBody VenuePointCheck body) {
        return venues.checkPoint(body);
    }

    @GetMapping("/{venueId}")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public Venue get(@PathVariable String venueId) {
        return venues.get(id(venueId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public Venue create(@Valid @RequestBody VenueInput body, @AuthenticationPrincipal Jwt jwt) {
        return venues.create(admin(jwt), body);
    }

    @PutMapping("/{venueId}")
    @PreAuthorize("hasRole('ADMIN')")
    public Venue update(@PathVariable String venueId, @Valid @RequestBody VenueInput body,
                        @AuthenticationPrincipal Jwt jwt) {
        return venues.update(admin(jwt), id(venueId), body);
    }

    @DeleteMapping("/{venueId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> delete(@PathVariable String venueId, @AuthenticationPrincipal Jwt jwt) {
        venues.delete(admin(jwt), id(venueId));
        return ResponseEntity.noContent().build();
    }

    private static Actor admin(Jwt jwt) {
        return new Actor("LECTURER", jwt.getSubject());
    }

    private static long id(String venueId) {
        try {
            return Long.parseLong(venueId);
        } catch (NumberFormatException e) {
            throw VenueService.notFound();
        }
    }
}
