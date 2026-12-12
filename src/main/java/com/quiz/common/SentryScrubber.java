package com.quiz.common;

import io.sentry.Breadcrumb;
import io.sentry.SentryEvent;
import io.sentry.SentryOptions;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;

@Component
public class SentryScrubber implements SentryOptions.BeforeSendCallback {
    @Override
    public SentryEvent execute(SentryEvent event, io.sentry.Hint hint) {
        if (event.getRequest() != null) {
            var request = event.getRequest();
            request.setUrl(scrubUrl(request.getUrl()));
            request.setQueryString(null);
            request.setCookies(null);
            request.setHeaders(null);
            request.setData(null);
            request.setEnvs(null);
            request.setOthers(null);
            request.setFragment(null);
        }
        event.setUser(null);
        event.setExtras(new java.util.HashMap<>());
        List<Breadcrumb> safe = new ArrayList<>();
        if (event.getBreadcrumbs() != null) {
            for (Breadcrumb breadcrumb : event.getBreadcrumbs()) {
                if ("console".equalsIgnoreCase(breadcrumb.getCategory())) continue;
                breadcrumb.getData().clear();
                breadcrumb.setMessage(null);
                safe.add(breadcrumb);
            }
            event.getBreadcrumbs().clear();
            event.getBreadcrumbs().addAll(safe);
        }
        return event;
    }

    private static String scrubUrl(String value) {
        if (value == null) return null;
        try {
            URI uri = new URI(value);
            String path = uri.getRawPath();
            if (path != null) path = path.replaceAll("(?<=/)[0-9]+(?=/|$)", "{id}");
            if (uri.isAbsolute()) return uri.getScheme() + "://" + uri.getRawAuthority() + path;
            return path;
        } catch (URISyntaxException ex) {
            String path = value.split("[?#]", 2)[0];
            return path.replaceAll("(?<=/)[0-9]+(?=/|$)", "{id}");
        }
    }
}
