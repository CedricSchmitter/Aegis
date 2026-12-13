-- Documents context: how documents name the household's house, such as its street address (issue #185, ADR-0004).
-- Household knowledge any member maintains in Settings; the automatic classification applies the house subject only
-- when its quote names one of these addresses. The header row exists once a member stored the list, even an empty
-- one; until then the configured aegis.documents.analysis.house-addresses apply. changed_by is not a foreign key:
-- identity owns members.
CREATE TABLE house_address_book (
    singleton  BOOLEAN     PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    version    BIGINT      NOT NULL CHECK (version > 0),
    changed_by UUID        NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE house_addresses (
    position INTEGER      PRIMARY KEY CHECK (position >= 0 AND position < 5),
    address  VARCHAR(120) NOT NULL CHECK (length(btrim(address)) > 0)
);
