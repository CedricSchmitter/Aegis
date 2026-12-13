package dev.aegis.identity.application.api;

import dev.aegis.shared.Actor;
import dev.aegis.shared.ProductLocale;
import java.util.List;

/** Self-service preferences of the authenticated member. */
public interface MemberPreferences {
    MemberSummary currentMember(Actor actor);

    MemberSummary changeLocale(Actor actor, ProductLocale locale);

    /** Stores palette and effects for the authenticated member only; other members keep their own. */
    MemberSummary changeAppearance(Actor actor, MemberAppearance appearance);

    void changePassword(Actor actor, String currentPassword, String newPassword);

    /**
     * Replaces the further names of the authenticated member, which the automatic classification uses to recognize
     * them in documents (ADR-0017).
     */
    MemberSummary changeKnownNames(Actor actor, List<String> names);
}
