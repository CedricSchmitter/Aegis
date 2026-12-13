package dev.aegis.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import dev.aegis.bootstrap.support.ApiClient;
import dev.aegis.bootstrap.support.PostgresIT;
import dev.aegis.documents.application.ports.HouseholdPersons;
import dev.aegis.identity.application.api.MemberDirectory;
import dev.aegis.shared.MemberId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Further names of a member are stored in PostgreSQL in their order (ADR-0017): a member replaces only their own list,
 * the directory and the documents context's persons port see it, invalid lists change nothing, and members stored
 * before the migration have none.
 */
class MemberKnownNamesIT extends PostgresIT {
    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MemberDirectory directory;

    @Autowired
    HouseholdPersons persons;

    private ApiClient loggedIn(String username) {
        ApiClient client = new ApiClient(port);
        assertThat(client.login(username, PASSWORD)).as("login " + username).isTrue();
        return client;
    }

    @AfterEach
    void clearNames() {
        jdbc.update("DELETE FROM member_known_names WHERE member_id IN (SELECT id FROM members WHERE username IN (?, ?))",
                ANNA, BEN);
    }

    @Test
    void aMemberStoresTheirFurtherNamesInOrderAndTheClassifierSeesThem() {
        ApiClient anna = loggedIn(ANNA);
        long versionBefore = version(ANNA);

        ApiClient.Response saved = anna.putJson("/api/members/me/names",
                "{\"names\":[\" Anna  Beispiel \",\"Anna Muster\",\"anna beispiel\"]}");

        assertThat(saved.status()).isEqualTo(200);
        assertThat(anna.json(saved).path("knownNames").toString()).isEqualTo("[\"Anna Beispiel\",\"Anna Muster\"]");
        assertThat(jdbc.queryForList("SELECT name FROM member_known_names k JOIN members m ON m.id = k.member_id"
                + " WHERE m.username = ? ORDER BY position", String.class, ANNA))
                .containsExactly("Anna Beispiel", "Anna Muster");
        assertThat(version(ANNA)).as("the member's optimistic-concurrency version").isGreaterThan(versionBefore);

        ApiClient ben = loggedIn(BEN);
        JsonNode listed = ben.json(ben.get("/api/members"));
        JsonNode annaEntry = null;
        for (JsonNode member : listed) {
            if (member.path("username").asText().equals(ANNA)) {
                annaEntry = member;
            }
        }
        assertThat(annaEntry).isNotNull();
        assertThat(annaEntry.path("knownNames").size()).isEqualTo(2);
        MemberId annaId = memberId(ANNA);
        assertThat(persons.named()).filteredOn(person -> person.id().equals(annaId)).singleElement()
                .satisfies(person -> assertThat(person.names()).containsExactly("Anna", "Anna Beispiel",
                        "Anna Muster"));
        assertThat(ben.json(ben.get("/api/auth/session")).path("member").path("knownNames").size())
                .as("another member's list is untouched").isZero();

        assertThat(anna.json(anna.putJson("/api/members/me/names", "{\"names\":[\"Anna Muster\"]}"))
                .path("knownNames").toString()).isEqualTo("[\"Anna Muster\"]");
        assertThat(jdbc.queryForList("SELECT position FROM member_known_names k JOIN members m"
                + " ON m.id = k.member_id WHERE m.username = ?", Integer.class, ANNA)).containsExactly(0);
    }

    @Test
    void invalidListsAreRejectedAndChangeNothing() {
        ApiClient anna = loggedIn(ANNA);
        anna.putJson("/api/members/me/names", "{\"names\":[\"Anna Beispiel\"]}");

        ApiClient.Response tooLong = anna.putJson("/api/members/me/names", "{\"names\":[\"" + "x".repeat(81) + "\"]}");
        StringBuilder many = new StringBuilder("{\"names\":[");
        for (int i = 0; i < 11; i++) {
            many.append(i == 0 ? "" : ",").append("\"Name ").append(i).append('"');
        }
        ApiClient.Response tooMany = anna.putJson("/api/members/me/names", many.append("]}").toString());

        assertThat(tooLong.status()).isEqualTo(400);
        assertThat(anna.json(tooLong).path("code").asText()).isEqualTo("member.names.invalid");
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(anna.json(tooMany).path("code").asText()).isEqualTo("member.names.tooMany");
        assertThat(anna.putJson("/api/members/me/names", "{}").status()).isEqualTo(400);
        assertThat(new ApiClient(port).putJson("/api/members/me/names", "{\"names\":[]}").status())
                .as("anonymous").isIn(401, 403);
        assertThat(directory.findMember(memberId(ANNA)).orElseThrow().knownNames()).containsExactly("Anna Beispiel");
    }

    @Test
    void membersStoredBeforeTheMigrationHaveNoFurtherNames() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO members (id, username, display_name, password_hash, locale, active, kind, created_at,"
                + " version) VALUES (?, ?, ?, ?, 'DE', FALSE, 'PERSON', ?, 0)", id, "legacy-" + id.toString()
                .substring(0, 8), "Legacy", "{noop}unused", java.sql.Timestamp.from(Instant.EPOCH));
        try {
            assertThat(directory.findMember(new MemberId(id)).orElseThrow().knownNames()).isEqualTo(List.of());
        } finally {
            jdbc.update("DELETE FROM members WHERE id = ?", id);
        }
    }

    private MemberId memberId(String username) {
        return new MemberId(jdbc.queryForObject("SELECT id FROM members WHERE username = ?", UUID.class, username));
    }

    private long version(String username) {
        return jdbc.queryForObject("SELECT version FROM members WHERE username = ?", Long.class, username);
    }
}
