package dev.aegis.documents.adapters.persistence;

import dev.aegis.documents.domain.house.HouseAddressRepository;
import dev.aegis.documents.domain.house.HouseAddresses;
import dev.aegis.shared.MemberId;
import dev.aegis.shared.StaleVersionException;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The house addresses in PostgreSQL: one header row with the version and the addresses in their order. A save
 * advances the header only from the version it was loaded with and rewrites the list in the same transaction.
 */
@Component
public class JdbcHouseAddressRepository implements HouseAddressRepository {
    private final JdbcClient jdbc;

    JdbcHouseAddressRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private record Header(long version, UUID changedBy, Timestamp changedAt) {
    }

    @Override
    public HouseAddresses load() {
        return jdbc.sql("SELECT version, changed_by, changed_at FROM house_address_book")
                .query((rs, row) -> new Header(rs.getLong("version"), rs.getObject("changed_by", UUID.class),
                        rs.getTimestamp("changed_at")))
                .optional()
                .map(header -> HouseAddresses.rehydrate(addresses(), header.version(),
                        new MemberId(header.changedBy()), header.changedAt().toInstant()))
                .orElseGet(HouseAddresses::none);
    }

    private List<String> addresses() {
        return jdbc.sql("SELECT address FROM house_addresses ORDER BY position").query(String.class).list();
    }

    @Override
    public void save(HouseAddresses addresses) {
        long previous = addresses.version() - 1;
        UUID by = addresses.changedBy().orElseThrow().value();
        Timestamp at = Timestamp.from(addresses.changedAt().orElseThrow());
        int written = previous == 0
                ? jdbc.sql("""
                        INSERT INTO house_address_book (version, changed_by, changed_at) VALUES (1, ?, ?)
                        ON CONFLICT (singleton) DO NOTHING""").params(by, at).update()
                : jdbc.sql("""
                        UPDATE house_address_book SET version = ?, changed_by = ?, changed_at = ?
                         WHERE version = ?""").params(addresses.version(), by, at, previous).update();
        if (written != 1) {
            long stored = jdbc.sql("SELECT version FROM house_address_book").query(Long.class).optional().orElse(0L);
            throw new StaleVersionException(HouseAddresses.RESOURCE, HouseAddresses.RESOURCE, previous, stored);
        }
        jdbc.sql("DELETE FROM house_addresses").update();
        List<String> list = addresses.addresses();
        for (int position = 0; position < list.size(); position++) {
            jdbc.sql("INSERT INTO house_addresses (position, address) VALUES (?, ?)").params(position,
                    list.get(position)).update();
        }
    }
}
