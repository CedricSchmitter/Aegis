package dev.aegis.operations.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.aegis.identity.application.api.MemberDirectory;
import dev.aegis.identity.application.api.MemberSummary;
import dev.aegis.notifications.application.api.NoticeDraft;
import dev.aegis.notifications.application.api.PublishNotice.PublishOutcome;
import dev.aegis.operations.application.ports.AiLoginSource.AiLoginAttention;
import dev.aegis.operations.application.ports.AiLoginSource.Stage;
import dev.aegis.shared.Actor;
import dev.aegis.shared.MemberId;
import dev.aegis.shared.ProductLocale;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AiLoginWatchServiceTest {
    private static final Instant END = Instant.parse("2027-01-09T06:24:58Z");

    private Instant now = Instant.parse("2026-12-28T12:00:00Z");
    private Optional<AiLoginAttention> attention = Optional.empty();
    private boolean unreadable;
    private int reads;
    private final MemberSummary anna = member("anna", true);
    private final List<NoticeDraft> published = new ArrayList<>();
    private final AiLoginWatchService watch = new AiLoginWatchService(() -> {
        reads++;
        if (unreadable) {
            throw new IllegalStateException("unreadable");
        }
        return attention;
    }, new MemberDirectory() {
        @Override
        public List<MemberSummary> listMembers(Actor actor) {
            return List.of(anna, member("former", false));
        }

        @Override
        public Optional<MemberSummary> findMember(MemberId id) {
            return Optional.empty();
        }
    }, draft -> {
        published.add(draft);
        return PublishOutcome.PUBLISHED;
    }, new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    });

    @Test
    void anEndingSignInRemindsActiveMembersOncePerStageAndEndDate() {
        watch.check();
        assertThat(published).isEmpty();

        nextHour(new AiLoginAttention(Stage.DUE, END));
        assertThat(published).singleElement().satisfies(draft -> {
            assertThat(draft.recipient()).isEqualTo(anna.id());
            assertThat(draft.kind()).isEqualTo("AI_LOGIN_EXPIRING");
            assertThat(draft.dedupKey()).isEqualTo("ai-login:DUE:2027-01-09");
            assertThat(draft.params()).isEqualTo(Map.of("stage", "DUE", "expiresAt", END.toString()));
            assertThat(draft.linkType()).isEqualTo("STATUS");
        });

        nextHour(new AiLoginAttention(Stage.URGENT, END));
        assertThat(published.getLast().dedupKey()).isEqualTo("ai-login:URGENT:2027-01-09");
    }

    @Test
    void aSignedOutCliRemindsOncePerCalendarWeek() {
        nextHour(new AiLoginAttention(Stage.SIGNED_OUT, null));
        nextHour(new AiLoginAttention(Stage.SIGNED_OUT, null));
        now = now.plus(Duration.ofDays(7));
        watch.check();

        assertThat(published).extracting(NoticeDraft::dedupKey).containsExactly("ai-login:SIGNED_OUT:2026-W53",
                "ai-login:SIGNED_OUT:2026-W53", "ai-login:SIGNED_OUT:2027-W1");
        assertThat(published.getFirst().params()).containsExactly(Map.entry("stage", "SIGNED_OUT"));
    }

    @Test
    void theSignInIsReadAtMostOnceAnHourButAgainRightAfterAFailure() {
        unreadable = true;
        assertThatThrownBy(watch::check).isInstanceOf(IllegalStateException.class);
        unreadable = false;
        watch.check();
        now = now.plus(Duration.ofMinutes(59));
        watch.check();
        assertThat(reads).isEqualTo(2);
        now = now.plus(Duration.ofMinutes(1));
        watch.check();
        assertThat(reads).isEqualTo(3);
    }

    private void nextHour(AiLoginAttention next) {
        now = now.plus(Duration.ofHours(1));
        attention = Optional.of(next);
        watch.check();
    }

    private static MemberSummary member(String name, boolean active) {
        return new MemberSummary(new MemberId(UUID.randomUUID()), name, name, ProductLocale.DE, active);
    }
}
