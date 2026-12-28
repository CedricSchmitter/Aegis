package dev.aegis.assistant.application.ports;

import java.time.Instant;

/**
 * Maintenance access to the CLI behind the personal subscription. It reports state and starts the CLI's own update; it
 * never signs in, and it never exposes the sign-in or the account behind it.
 */
public interface SubscriptionCli {
    /** Whether a subscription CLI is set up on the server at all. */
    boolean configured();

    /** @throws ModelCallException when the state cannot be read */
    State state();

    /**
     * Starts an update in the background unless one is running, and returns the state either way.
     *
     * @throws ModelCallException when the update could not be requested
     */
    State startUpdate();

    /** {@code signedIn} is null when the CLI did not answer; the other values are null when unknown. */
    record State(String version, Boolean signedIn, Instant loginExpiresAt, Update update) {
    }

    enum UpdateState {
        RUNNING,
        SUCCEEDED,
        FAILED
    }

    /** The running or latest update since the executor started. */
    record Update(UpdateState state, Instant startedAt, Instant finishedAt, String fromVersion, String toVersion) {
    }
}
