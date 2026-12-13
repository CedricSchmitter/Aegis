package dev.aegis.identity.adapters.rest;

import dev.aegis.identity.application.api.MemberKind;
import dev.aegis.identity.application.api.MemberSummary;
import dev.aegis.shared.ProductLocale;
import java.util.List;

/**
 * REST representation of a member. Locale and kind use their stable enum values; only a {@code PERSON} can be what a
 * document is about, while every member can be responsible for a task. {@code knownNames} are further names
 * documents use for the member, household knowledge that helps recognize the person.
 */
public record MemberDto(String id, String username, String displayName, ProductLocale locale, MemberKind kind,
        List<String> knownNames) {
    static MemberDto from(MemberSummary summary) {
        return new MemberDto(summary.id().toString(), summary.username(), summary.displayName(), summary.locale(),
                summary.kind(), summary.knownNames());
    }
}
