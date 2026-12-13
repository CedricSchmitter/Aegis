package dev.aegis.documents.application.ports;

import dev.aegis.shared.MemberId;
import java.util.List;
import java.util.Objects;

/**
 * The persons of the household: the members a document can be about. Implemented with the identity context's public
 * member directory; the household's assistant account is never one of them (ADR-0017).
 */
public interface HouseholdPersons {
    /** A person and the names a document may call them by: the display name first, then further known names. */
    record Person(MemberId id, List<String> names) {
        public Person {
            Objects.requireNonNull(id, "id");
            names = List.copyOf(names);
        }
    }

    /** Active persons of the household, in a stable order. */
    default List<MemberId> persons() {
        return named().stream().map(Person::id).toList();
    }

    /** Active persons of the household with their known names, in a stable order. */
    List<Person> named();
}
