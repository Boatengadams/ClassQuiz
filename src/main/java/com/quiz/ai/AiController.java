package com.quiz.ai;

import com.quiz.ai.AiDtos.AiGenerationResult;
import com.quiz.ai.AiDtos.AiQuestionsRequest;
import com.quiz.ai.AiDtos.AiRewriteRequest;
import com.quiz.ai.AiDtos.AiRewriteResult;
import com.quiz.ai.AiDtos.AiUsage;
import com.quiz.common.ApiException;
import jakarta.validation.Valid;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** AI question generation (api/openapi.yaml, tag "AI"). */
@RestController
@PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
@EnableConfigurationProperties(AiProperties.class)
public class AiController {

    /** The route whose uploads may be up to 20 MB (see course/UploadLimitAdvice). */
    public static final String QUESTIONS_PATH = "/ai/questions";

    private final AiService ai;

    public AiController(AiService ai) {
        this.ai = ai;
    }

    @PostMapping(path = QUESTIONS_PATH, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public AiGenerationResult generate(@Valid @ModelAttribute AiQuestionsRequest request,
                                       @AuthenticationPrincipal Jwt jwt) {
        return ai.generate(staff(jwt), request);
    }

    /** B20: rewrite one draft, or make it harder or easier. */
    @PostMapping(path = "/ai/questions/{questionId}/rewrite", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AiRewriteResult rewrite(@PathVariable String questionId, @Valid @RequestBody AiRewriteRequest request,
                                   @AuthenticationPrincipal Jwt jwt) {
        return ai.rewrite(staff(jwt), questionId, request);
    }

    @GetMapping("/ai/usage")
    public AiUsage usage(@AuthenticationPrincipal Jwt jwt) {
        return ai.usage(staff(jwt));
    }

    private static AiService.Staff staff(Jwt jwt) {
        if (!"LECTURER".equals(jwt.getClaimAsString("typ"))) {
            throw ApiException.forbidden("forbidden", "You don't have access to this.");
        }
        try {
            return new AiService.Staff(Long.parseLong(jwt.getSubject()), "ADMIN".equals(jwt.getClaimAsString("role")));
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
    }
}
