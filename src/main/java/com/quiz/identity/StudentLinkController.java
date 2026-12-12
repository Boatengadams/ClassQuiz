package com.quiz.identity;

import com.quiz.common.RefreshCookies;
import com.quiz.identity.AuthDtos.AuthResponse;
import com.quiz.identity.AuthService.Session;
import com.quiz.identity.LinkService.LinkInput;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** First Google sign-in: link the Google account to the student by index number + ref number or link code (B47). */
@RestController
public class StudentLinkController {

    public record LinkRequest(
            @NotBlank @Size(max = 30) String indexNumber,
            @Size(min = 1, max = 30) String refNumber,
            @Size(min = 1, max = 20) String linkCode,
            @NotNull Boolean consent,
            @NotBlank @Size(max = 20) String consentVersion) {

        @Override
        public String toString() {
            return "LinkRequest[indexNumber=" + indexNumber + ", refNumber=***, linkCode=***]";
        }
    }

    private final LinkService links;
    private final RefreshCookies refreshCookies;
    private final LinkCookies linkCookies;

    public StudentLinkController(LinkService links, RefreshCookies refreshCookies, LinkCookies linkCookies) {
        this.links = links;
        this.refreshCookies = refreshCookies;
        this.linkCookies = linkCookies;
    }

    @PostMapping("/students/link")
    public AuthResponse link(@CookieValue(name = LinkCookies.NAME, required = false) String linkToken,
                             @Valid @RequestBody LinkRequest body, HttpServletRequest req, HttpServletResponse res) {
        Session session = links.link(linkToken,
                new LinkInput(body.indexNumber(), body.refNumber(), body.linkCode(), body.consent(),
                        body.consentVersion()));
        linkCookies.clear(req, res);
        refreshCookies.set(req, res, session.refreshToken());
        return session.body();
    }
}
