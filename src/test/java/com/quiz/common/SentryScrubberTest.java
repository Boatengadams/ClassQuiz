package com.quiz.common;

import io.sentry.Breadcrumb;
import io.sentry.Hint;
import io.sentry.SentryEvent;
import io.sentry.protocol.Request;
import io.sentry.protocol.User;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SentryScrubberTest {

    @Test
    void removesPrivateRequestAndUserDataAndNormalizesNumericPathSegments() {
        SentryEvent event = new SentryEvent();
        Request request = new Request();
        request.setUrl("https://x/api/quiz-runs/42/answers?ticket=abc");
        request.setQueryString("ticket=abc");
        request.setCookies("session=secret");
        request.setHeaders(Map.of("Authorization", "Bearer secret", "Cookie", "session=secret"));
        request.setData("private body");
        event.setRequest(request);
        event.setUser(new User());
        event.getUser().setId("student-1");
        event.getUser().setEmail("student@example.test");
        event.getUser().setIpAddress("192.0.2.10");
        event.setExtras(new HashMap<>(Map.of("indexNumber", "123456")));
        event.setBreadcrumbs(new java.util.ArrayList<>());
        Breadcrumb breadcrumb = new Breadcrumb();
        breadcrumb.setData("url", "/api/checkin?code=123456");
        event.getBreadcrumbs().add(breadcrumb);

        new SentryScrubber().execute(event, new Hint());

        assertThat(request.getUrl()).isEqualTo("https://x/api/quiz-runs/{id}/answers");
        assertThat(request.getQueryString()).isNull();
        assertThat(request.getCookies()).isNull();
        assertThat(request.getHeaders()).isNull();
        assertThat(request.getData()).isNull();
        assertThat(event.getUser()).isNull();
        assertThat(event.getExtras()).isEmpty();
        assertThat(breadcrumb.getData()).isEmpty();
    }
}
