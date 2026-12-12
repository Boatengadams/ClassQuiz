package com.quiz.push;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the Push routes (api/openapi.yaml, tag Push). */
public final class PushDtos {

    /** Printable ASCII, as push services issue them; the scheme and host are checked by {@link PushEndpoints}. */
    static final String ENDPOINT = "^[\\x21-\\x7E]+$";

    private PushDtos() {
    }

    /** The VAPID public key, or null when push is off. */
    public record PushPublicKey(String publicKey) {
    }

    /** What the browser's {@code PushSubscription.toJSON()} gives, minus {@code expirationTime}. */
    public record PushSubscription(@NotNull @Size(max = 2048) @Pattern(regexp = ENDPOINT) String endpoint,
                                   @NotNull @Valid Keys keys) {
    }

    public record Keys(@NotBlank @Size(max = 200) String p256dh, @NotBlank @Size(max = 100) String auth) {
    }

    public record PushSubscriptionRef(@NotNull @Size(max = 2048) @Pattern(regexp = ENDPOINT) String endpoint) {
    }
}
