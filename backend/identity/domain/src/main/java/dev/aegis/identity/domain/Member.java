package dev.aegis.identity.domain;

import dev.aegis.shared.InvalidInputException;
import dev.aegis.shared.MemberId;
import dev.aegis.shared.ProductLocale;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A household member with an individual login. Membership in the single shared household is implicit for this
 * release; the aggregate protects credential and preference invariants. A member is a person or the household's
 * assistant account ({@link MemberKind}); a person never becomes the assistant by accident, only through
 * {@link #designateAssistant(String)}. Besides the display name, a member may record further names documents use for
 * them, such as the full name or a birth name; they help the automatic classification recognize the person and carry
 * no authority.
 */
public final class Member {
    public static final int MIN_PASSWORD_LENGTH = 10;
    public static final int MAX_KNOWN_NAMES = 10;
    public static final int MAX_NAME_LENGTH = 80;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");

    private final MemberId id;
    private final Username username;
    private String displayName;
    private PasswordHash passwordHash;
    private ProductLocale locale;
    private Appearance appearance;
    private boolean active;
    private MemberKind kind;
    private List<String> knownNames;
    private final Instant createdAt;

    private Member(MemberId id, Username username, String displayName, PasswordHash passwordHash, ProductLocale locale,
            Appearance appearance, boolean active, MemberKind kind, List<String> knownNames, Instant createdAt) {
        this.id = Objects.requireNonNull(id);
        this.username = Objects.requireNonNull(username);
        this.displayName = requireDisplayName(displayName);
        this.passwordHash = Objects.requireNonNull(passwordHash);
        this.locale = Objects.requireNonNull(locale);
        this.appearance = Objects.requireNonNull(appearance);
        this.active = active;
        this.kind = Objects.requireNonNull(kind);
        this.knownNames = List.copyOf(knownNames);
        this.createdAt = Objects.requireNonNull(createdAt);
    }

    public static Member register(Username username, String displayName, String plainPassword, PasswordHasher hasher,
            ProductLocale locale, Instant now) {
        return register(username, displayName, plainPassword, hasher, locale, MemberKind.PERSON, now);
    }

    public static Member register(Username username, String displayName, String plainPassword, PasswordHasher hasher,
            ProductLocale locale, MemberKind kind, Instant now) {
        requirePasswordPolicy(plainPassword);
        return new Member(MemberId.random(), username, displayName, hasher.hash(plainPassword), locale,
                Appearance.DEFAULT, true, kind, List.of(), now);
    }

    /** Rehydrates a persisted member without re-validating credentials. */
    public static Member rehydrate(MemberId id, Username username, String displayName, PasswordHash passwordHash,
            ProductLocale locale, Appearance appearance, boolean active, MemberKind kind, Instant createdAt) {
        return rehydrate(id, username, displayName, passwordHash, locale, appearance, active, kind, List.of(),
                createdAt);
    }

    /** Rehydrates a persisted member with the further names stored for them. */
    public static Member rehydrate(MemberId id, Username username, String displayName, PasswordHash passwordHash,
            ProductLocale locale, Appearance appearance, boolean active, MemberKind kind, List<String> knownNames,
            Instant createdAt) {
        return new Member(id, username, displayName, passwordHash, locale, appearance, active, kind, knownNames,
                createdAt);
    }

    public boolean passwordMatches(String plainPassword, PasswordHasher hasher) {
        return active && hasher.matches(plainPassword, passwordHash);
    }

    public void changePassword(String currentPassword, String newPassword, PasswordHasher hasher) {
        if (!hasher.matches(currentPassword, passwordHash)) {
            throw new InvalidInputException("password.current.mismatch", "Current password does not match");
        }
        requirePasswordPolicy(newPassword);
        this.passwordHash = hasher.hash(newPassword);
    }

    public void changeLocale(ProductLocale newLocale) {
        this.locale = Objects.requireNonNull(newLocale);
    }

    /** Palette and effects are the member's own choice, like the locale; they never affect other members. */
    public void changeAppearance(Appearance newAppearance) {
        this.appearance = Objects.requireNonNull(newAppearance);
    }

    public void rename(String newDisplayName) {
        this.displayName = requireDisplayName(newDisplayName);
    }

    /**
     * Replaces the further names of this member. Names are trimmed with single spaces; blank entries, repeats (ignoring
     * case) and the display name itself are dropped, so the list only holds what adds to the display name.
     *
     * @throws InvalidInputException {@code member.names.tooMany} or {@code member.names.invalid}
     */
    public void replaceKnownNames(List<String> names) {
        Map<String, String> distinct = new LinkedHashMap<>();
        for (String raw : names == null ? List.<String>of() : names) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String name = WHITESPACE.matcher(raw.strip()).replaceAll(" ");
            if (name.length() > MAX_NAME_LENGTH || CONTROL.matcher(name).find()) {
                throw new InvalidInputException("member.names.invalid",
                        "Each name must be 1 to " + MAX_NAME_LENGTH + " characters without control characters",
                        Map.of("max", String.valueOf(MAX_NAME_LENGTH)));
            }
            String key = name.toLowerCase(Locale.ROOT);
            if (!key.equals(displayName.toLowerCase(Locale.ROOT))) {
                distinct.putIfAbsent(key, name);
            }
        }
        if (distinct.size() > MAX_KNOWN_NAMES) {
            throw new InvalidInputException("member.names.tooMany", "At most " + MAX_KNOWN_NAMES + " further names",
                    Map.of("max", String.valueOf(MAX_KNOWN_NAMES)));
        }
        this.knownNames = List.copyOf(distinct.values());
    }

    public void deactivate() {
        this.active = false;
    }

    /**
     * Makes this member the household's assistant account, shown under {@code assistantName}. Idempotent: an
     * assistant keeps its kind and its current name, so a later rename survives repeated designation.
     *
     * @return whether the member changed
     */
    public boolean designateAssistant(String assistantName) {
        if (kind == MemberKind.ASSISTANT) {
            return false;
        }
        String name = requireDisplayName(assistantName);
        this.kind = MemberKind.ASSISTANT;
        this.displayName = name;
        return true;
    }

    public MemberId id() {
        return id;
    }

    public Username username() {
        return username;
    }

    public String displayName() {
        return displayName;
    }

    public PasswordHash passwordHash() {
        return passwordHash;
    }

    public ProductLocale locale() {
        return locale;
    }

    public Appearance appearance() {
        return appearance;
    }

    public boolean isActive() {
        return active;
    }

    public MemberKind kind() {
        return kind;
    }

    public boolean isPerson() {
        return kind == MemberKind.PERSON;
    }

    /** Further names documents may use for this member, in the order the member entered them. */
    public List<String> knownNames() {
        return knownNames;
    }

    public Instant createdAt() {
        return createdAt;
    }

    private static String requireDisplayName(String value) {
        if (value == null || value.isBlank() || value.length() > 80) {
            throw new InvalidInputException("displayName.invalid", "Display name must be 1 to 80 characters");
        }
        return value.trim();
    }

    private static void requirePasswordPolicy(String plainPassword) {
        if (plainPassword == null || plainPassword.length() < MIN_PASSWORD_LENGTH) {
            throw new InvalidInputException("password.tooShort",
                    "Password must have at least " + MIN_PASSWORD_LENGTH + " characters");
        }
    }
}
