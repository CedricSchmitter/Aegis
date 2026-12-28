package dev.aegis.operations.application.ports;

import java.time.Instant;
import java.util.Optional;

/** Reads whether the sign-in of the AI subscription needs a member's attention. */
public interface AiLoginSource {
    /** Empty while nothing has to be done, also when no subscription is set up or its state cannot be read. */
    Optional<AiLoginAttention> attention();

    enum Stage {
        /** The sign-in ends within the next two weeks. */
        DUE,
        /** The sign-in can end any day now. */
        URGENT,
        SIGNED_OUT
    }

    /** {@code expiresAt} is null when signed out. */
    record AiLoginAttention(Stage stage, Instant expiresAt) {
    }
}
