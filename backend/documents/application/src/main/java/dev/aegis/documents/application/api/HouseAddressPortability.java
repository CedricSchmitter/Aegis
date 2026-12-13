package dev.aegis.documents.application.api;

import dev.aegis.shared.Actor;
import java.util.List;
import java.util.Optional;

/** Export and restore of the stored house addresses; the configured fallback is installation setup, not data. */
public interface HouseAddressPortability {

    /** The stored addresses, or empty when the household has never stored any. */
    Optional<List<String>> exportHouseAddresses(Actor actor);

    /**
     * Stores the exported addresses unless the household already stored its own: an existing choice is kept, like
     * other household settings, and a difference is returned as a restore warning.
     */
    Optional<String> restoreHouseAddresses(Actor actor, List<String> addresses);
}
