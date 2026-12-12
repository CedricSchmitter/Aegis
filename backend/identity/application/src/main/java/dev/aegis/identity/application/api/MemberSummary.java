package dev.aegis.identity.application.api;

import dev.aegis.shared.MemberId;
import dev.aegis.shared.ProductLocale;
import java.util.List;
import java.util.Objects;

/**
 * Public read model of a member for other contexts and inbound adapters. Never carries credentials. The appearance is
 * the member's own presentation preference; it carries no authority. {@code knownNames} are further names documents
 * use for the member (full name, birth name), household knowledge for recognizing the person.
 */
public record MemberSummary(MemberId id, String username, String displayName, ProductLocale locale, boolean active,
        MemberKind kind, MemberAppearance appearance, List<String> knownNames) {
    public MemberSummary {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(appearance, "appearance");
        knownNames = knownNames == null ? List.of() : List.copyOf(knownNames);
    }

    /** A member without further names. */
    public MemberSummary(MemberId id, String username, String displayName, ProductLocale locale, boolean active,
            MemberKind kind, MemberAppearance appearance) {
        this(id, username, displayName, locale, active, kind, appearance, List.of());
    }

    /** A member with the default appearance. */
    public MemberSummary(MemberId id, String username, String displayName, ProductLocale locale, boolean active,
            MemberKind kind) {
        this(id, username, displayName, locale, active, kind, MemberAppearance.DEFAULT);
    }

    /** A person of the household, the default for members stored before member kinds existed. */
    public MemberSummary(MemberId id, String username, String displayName, ProductLocale locale, boolean active) {
        this(id, username, displayName, locale, active, MemberKind.PERSON);
    }

    public boolean isPerson() {
        return kind == MemberKind.PERSON;
    }
}
