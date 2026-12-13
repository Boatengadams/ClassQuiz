package com.quiz.analytics;

import com.quiz.analytics.AnalyticsDtos.Batch;
import com.quiz.analytics.AnalyticsDtos.Settings;
import com.quiz.analytics.AnalyticsService.Owner;
import com.quiz.common.ApiException;
import com.quiz.identity.AuthDtos.User;
import com.quiz.identity.AuthService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** B41: usage events and the caller's own "Share usage data" switch. Any signed-in account. */
@RestController
@RequestMapping("/analytics")
@PreAuthorize("hasAnyRole('STUDENT', 'LECTURER', 'ADMIN', 'TA')")
public class AnalyticsController {

    private final AnalyticsService analytics;
    private final AuthService auth;
    private final ObjectMapper mapper;
    private final Validator validator;

    public AnalyticsController(AnalyticsService analytics, AuthService auth, ObjectMapper mapper, Validator validator) {
        this.analytics = analytics;
        this.auth = auth;
        this.mapper = mapper;
        this.validator = validator;
    }

    @PostMapping("/events")
    public ResponseEntity<Void> events(@RequestBody JsonNode body, @AuthenticationPrincipal Jwt jwt) {
        Owner owner = owner(jwt);
        StrictFields.check(body);   // only the contract's fields, before anything is read
        Batch batch;
        try {
            batch = mapper.treeToValue(body, Batch.class);
        } catch (JacksonException e) {
            throw ApiException.badRequest("validation_failed", "Some fields are invalid.");
        }
        Set<ConstraintViolation<Batch>> problems = validator.validate(batch);
        if (!problems.isEmpty()) {
            Map<String, String> fields = new TreeMap<>();
            problems.forEach(p -> fields.putIfAbsent(p.getPropertyPath().toString(), p.getMessage()));
            throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "Some fields are invalid.",
                    Map.of("fields", fields));
        }
        analytics.accept(owner, batch);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/settings")
    public User settings(@Valid @RequestBody Settings body, @AuthenticationPrincipal Jwt jwt) {
        Owner owner = owner(jwt);
        analytics.requireActive(owner);   // before anything is written
        if (body.consentVersion() != null && "STUDENT".equals(owner.type())) {
            auth.acceptStudentConsent(owner.id(), body.consentVersion());
        }
        analytics.setShareUsage(owner, body.shareUsage());
        return "STUDENT".equals(owner.type())
                ? auth.studentMe(owner.id(), Boolean.TRUE.equals(jwt.getClaimAsBoolean("pkv")))
                : auth.me(owner.id());
    }

    static Owner owner(Jwt jwt) {
        String typ = jwt.getClaimAsString("typ");
        if (!"STUDENT".equals(typ) && !"LECTURER".equals(typ)) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        try {
            return new Owner(typ, Long.parseLong(jwt.getSubject()));
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
    }
}
