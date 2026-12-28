package dev.aegis.assistant.application.api;

import dev.aegis.shared.Actor;

/**
 * State and update of the CLI behind the personal subscription. Signing in is deliberately not offered: it belongs to
 * the provider's own flow on the server.
 */
public interface SubscriptionMaintenance {
    /** Also open to household processes, which remind the members of an ending sign-in. */
    SubscriptionView status(Actor actor);

    /** Starts the CLI's own update in the background; while one is running, nothing new is started. */
    SubscriptionView startUpdate(Actor actor);
}
