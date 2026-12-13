-- Identity context: further names documents use for a member, such as the full name or a birth name (issue #183,
-- ADR-0017). They help the automatic classification recognize a person and carry no authority. Existing members start
-- without further names.
CREATE TABLE member_known_names (
    member_id UUID NOT NULL REFERENCES members (id) ON DELETE CASCADE,
    position INTEGER NOT NULL,
    name VARCHAR(80) NOT NULL,
    PRIMARY KEY (member_id, position),
    CONSTRAINT member_known_names_position_check CHECK (position >= 0 AND position < 10),
    CONSTRAINT member_known_names_name_check CHECK (length(btrim(name)) > 0)
);
