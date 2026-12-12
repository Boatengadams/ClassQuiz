package com.quiz.push;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The VAPID keys from {@code VAPID_PUBLIC_KEY}, {@code VAPID_PRIVATE_KEY} and {@code VAPID_SUBJECT}. With none set,
 * push is off and the app runs as before. Set but unusable (one missing, not a matching P-256 pair, or a subject
 * that isn't {@code mailto:} or {@code https:}), push is also off and a warning names the variables, never values.
 */
@Component
class PushKeys {

    private static final Logger log = LoggerFactory.getLogger(PushKeys.class);

    private final Optional<Vapid> vapid;

    PushKeys(@Value("${app.push.vapid-public-key:}") String publicKey,
             @Value("${app.push.vapid-private-key:}") String privateKey,
             @Value("${app.push.vapid-subject:}") String subject, Clock clock) {
        this.vapid = Vapid.of(publicKey, privateKey, subject, clock);
        if (vapid.isEmpty()) {
            List<String> set = new ArrayList<>();
            if (!blank(publicKey)) {
                set.add("VAPID_PUBLIC_KEY");
            }
            if (!blank(privateKey)) {
                set.add("VAPID_PRIVATE_KEY");
            }
            if (!blank(subject)) {
                set.add("VAPID_SUBJECT");
            }
            if (set.isEmpty()) {
                log.info("Web push is off: VAPID_PUBLIC_KEY, VAPID_PRIVATE_KEY and VAPID_SUBJECT are not set");
            } else {
                log.warn("Web push is off: {} set, but the three VAPID variables must all be set, the keys a matching "
                        + "P-256 pair (base64url) and the subject mailto: or https:", set);
            }
        }
    }

    Optional<Vapid> vapid() {
        return vapid;
    }

    boolean enabled() {
        return vapid.isPresent();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
