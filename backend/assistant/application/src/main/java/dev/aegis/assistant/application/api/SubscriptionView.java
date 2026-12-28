package dev.aegis.assistant.application.api;

import java.time.Instant;

/**
 * The CLI behind the personal subscription. {@code state} is NOT_CONFIGURED, UNAVAILABLE (its state cannot be read),
 * SIGNED_IN or SIGNED_OUT. {@code renewal} is NOT_DUE, DUE or URGENT and null unless signed in with a known end.
 */
public record SubscriptionView(String state, String version, Instant loginExpiresAt, String renewal,
        UpdateView update) {
    public static final String NOT_CONFIGURED = "NOT_CONFIGURED";
    public static final String UNAVAILABLE = "UNAVAILABLE";
    public static final String SIGNED_IN = "SIGNED_IN";
    public static final String SIGNED_OUT = "SIGNED_OUT";
    public static final String NOT_DUE = "NOT_DUE";
    public static final String DUE = "DUE";
    public static final String URGENT = "URGENT";

    /** {@code state} is RUNNING, SUCCEEDED or FAILED; versions and {@code finishedAt} are null while unknown. */
    public record UpdateView(String state, Instant startedAt, Instant finishedAt, String fromVersion,
            String toVersion) {
    }

    public static SubscriptionView of(String state) {
        return new SubscriptionView(state, null, null, null, null);
    }
}
