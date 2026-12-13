package dev.aegis.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import dev.aegis.bootstrap.support.ApiClient;
import dev.aegis.bootstrap.support.PostgresIT;
import dev.aegis.documents.application.api.HouseAddressSettings;
import dev.aegis.identity.application.api.MemberCredentialsQuery;
import dev.aegis.shared.Actor;
import dev.aegis.shared.StaleVersionException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The household's house addresses are stored in PostgreSQL in their order (ADR-0004): any member replaces the list,
 * every member sees it, an edit of an older version is refused even when two members save at the same moment, and
 * invalid lists change nothing.
 */
class HouseAddressesIT extends PostgresIT {
    private static final String PATH = "/api/house-addresses";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    HouseAddressSettings houses;

    @Autowired
    MemberCredentialsQuery members;

    private ApiClient loggedIn(String username) {
        ApiClient client = new ApiClient(port);
        assertThat(client.login(username, PASSWORD)).as("login " + username).isTrue();
        return client;
    }

    @BeforeEach
    @AfterEach
    void clear() {
        jdbc.update("DELETE FROM house_addresses");
        jdbc.update("DELETE FROM house_address_book");
    }

    @Test
    void aMemberStoresTheAddressesInOrderAndAnotherMemberContinuesFromThatVersion() {
        ApiClient anna = loggedIn(ANNA);
        JsonNode initial = anna.json(anna.get(PATH));
        assertThat(initial.path("source").asText()).isEqualTo("NONE");
        assertThat(initial.path("version").asLong()).isZero();

        ApiClient.Response saved = anna.putJson(PATH, "{\"addresses\":[\" Lindenweg  12 \",\"Lindenweg 12, 12345 "
                + "Musterstadt\",\"lindenweg 12\"],\"expectedVersion\":0}");

        assertThat(saved.status()).isEqualTo(200);
        JsonNode body = anna.json(saved);
        assertThat(body.path("addresses").toString())
                .isEqualTo("[\"Lindenweg 12\",\"Lindenweg 12, 12345 Musterstadt\"]");
        assertThat(body.path("source").asText()).isEqualTo("HOUSEHOLD");
        assertThat(body.path("version").asLong()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT address FROM house_addresses ORDER BY position", String.class))
                .containsExactly("Lindenweg 12", "Lindenweg 12, 12345 Musterstadt");

        ApiClient ben = loggedIn(BEN);
        JsonNode seen = ben.json(ben.get(PATH));
        assertThat(seen.path("changedBy").asText())
                .isEqualTo(members.findCredentials(ANNA).orElseThrow().id().toString());
        assertThat(ben.putJson(PATH, "{\"addresses\":[\"Birkenallee 3\"],\"expectedVersion\":0}").status())
                .as("an edit of an older version").isEqualTo(409);
        JsonNode emptied = ben.json(ben.putJson(PATH, "{\"addresses\":[],\"expectedVersion\":1}"));
        assertThat(emptied.path("addresses").size()).isZero();
        assertThat(emptied.path("source").asText()).as("an empty list is a stored choice").isEqualTo("HOUSEHOLD");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM house_addresses", Integer.class)).isZero();
    }

    @Test
    void twoMembersSavingTheFirstListAtOnceStoreExactlyOne() throws Exception {
        Actor anna = new Actor(members.findCredentials(ANNA).orElseThrow().id());
        Actor ben = new Actor(members.findCredentials(BEN).orElseThrow().id());
        CountDownLatch start = new CountDownLatch(1);
        List<Callable<String>> saves = List.of(save(start, anna, "Lindenweg 12"), save(start, ben, "Birkenallee 3"));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<String> outcomes = new ArrayList<>();
        try {
            List<Future<String>> futures = saves.stream().map(pool::submit).toList();
            start.countDown();
            for (Future<String> future : futures) {
                outcomes.add(future.get());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(outcomes).containsExactlyInAnyOrder("saved", "stale");
        assertThat(houses.houseAddresses(anna).version()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM house_addresses", Integer.class)).isEqualTo(1);
    }

    private Callable<String> save(CountDownLatch start, Actor actor, String address) {
        return () -> {
            start.await();
            try {
                houses.replaceHouseAddresses(actor, List.of(address), 0);
                return "saved";
            } catch (StaleVersionException stale) {
                return "stale";
            }
        };
    }

    @Test
    void invalidListsAreRejectedAndChangeNothing() {
        ApiClient anna = loggedIn(ANNA);
        anna.putJson(PATH, "{\"addresses\":[\"Lindenweg 12\"],\"expectedVersion\":0}");

        ApiClient.Response tooLong = anna.putJson(PATH,
                "{\"addresses\":[\"" + "x".repeat(121) + "\"],\"expectedVersion\":1}");
        ApiClient.Response tooMany = anna.putJson(PATH,
                "{\"addresses\":[\"A 1\",\"B 2\",\"C 3\",\"D 4\",\"E 5\",\"F 6\"],\"expectedVersion\":1}");

        assertThat(tooLong.status()).isEqualTo(400);
        assertThat(anna.json(tooLong).path("code").asText()).isEqualTo("house.addresses.invalid");
        assertThat(tooMany.status()).isEqualTo(400);
        assertThat(anna.json(tooMany).path("code").asText()).isEqualTo("house.addresses.tooMany");
        assertThat(anna.putJson(PATH, "{\"expectedVersion\":1}").status()).isEqualTo(400);
        assertThat(new ApiClient(port).get(PATH).status()).as("anonymous").isIn(401, 403);
        assertThat(new ApiClient(port).putJson(PATH, "{\"addresses\":[],\"expectedVersion\":1}").status())
                .as("anonymous").isIn(401, 403);
        assertThat(jdbc.queryForList("SELECT address FROM house_addresses", String.class))
                .containsExactly("Lindenweg 12");
    }
}
