package dev.aegis.assistant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.aegis.assistant.application.api.SubscriptionView;
import dev.aegis.assistant.application.ports.ModelCallException;
import dev.aegis.assistant.application.ports.SubscriptionCli;
import dev.aegis.assistant.domain.FailureCategory;
import dev.aegis.shared.Actor;
import dev.aegis.shared.HouseholdAccess;
import dev.aegis.shared.MemberId;
import dev.aegis.shared.NotAuthorizedException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SubscriptionServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-28T12:00:00Z");
    private static final Actor MEMBER = new Actor(new MemberId(UUID.randomUUID()));
    private static final Actor STRANGER = new Actor(new MemberId(UUID.randomUUID()));
    private static final Actor PROCESS = Actor.householdProcess("watch");

    private final FakeCli cli = new FakeCli();
    private final SubscriptionService service = new SubscriptionService(cli, new HouseholdAccess() {
        @Override
        public void requireMember(Actor actor) {
            if (!actor.equals(MEMBER)) {
                throw new NotAuthorizedException("not a member");
            }
        }

        @Override
        public void requireReader(Actor actor) {
            if (!actor.isHouseholdProcess()) {
                requireMember(actor);
            }
        }
    }, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void theRenewalBecomesDueTwoWeeksAndUrgentFourDaysBeforeTheEnd() {
        assertThat(renewalWith(Duration.ofDays(14).plusSeconds(1))).isEqualTo(SubscriptionView.NOT_DUE);
        assertThat(renewalWith(Duration.ofDays(14))).isEqualTo(SubscriptionView.DUE);
        assertThat(renewalWith(Duration.ofDays(4).plusSeconds(1))).isEqualTo(SubscriptionView.DUE);
        assertThat(renewalWith(Duration.ofDays(4))).isEqualTo(SubscriptionView.URGENT);
        assertThat(renewalWith(Duration.ofDays(-1))).isEqualTo(SubscriptionView.URGENT);
    }

    @Test
    void aSignedOutOrUnknownSignInHasNoRenewal() {
        cli.state = new SubscriptionCli.State("2.1.346", false, null, null);
        assertThat(service.status(MEMBER)).isEqualTo(
                new SubscriptionView(SubscriptionView.SIGNED_OUT, "2.1.346", null, null, null));
        cli.state = new SubscriptionCli.State("2.1.346", null, null, null);
        assertThat(service.status(MEMBER).state()).isEqualTo(SubscriptionView.UNAVAILABLE);
        cli.state = new SubscriptionCli.State("2.1.346", true, null, null);
        assertThat(service.status(MEMBER).renewal()).isNull();
    }

    @Test
    void aMissingOrUnreachableCliIsAStateNotAnError() {
        cli.state = null;
        assertThat(service.status(MEMBER)).isEqualTo(SubscriptionView.of(SubscriptionView.UNAVAILABLE));
        assertThat(service.startUpdate(MEMBER)).isEqualTo(SubscriptionView.of(SubscriptionView.UNAVAILABLE));
        cli.configured = false;
        assertThat(service.status(MEMBER)).isEqualTo(SubscriptionView.of(SubscriptionView.NOT_CONFIGURED));
    }

    @Test
    void householdProcessesMayReadButOnlyMembersMayUpdate() {
        cli.state = new SubscriptionCli.State("2.1.346", true, null, null);
        assertThat(service.status(PROCESS).state()).isEqualTo(SubscriptionView.SIGNED_IN);
        assertThatThrownBy(() -> service.startUpdate(PROCESS)).isInstanceOf(NotAuthorizedException.class);
        assertThatThrownBy(() -> service.status(STRANGER)).isInstanceOf(NotAuthorizedException.class);
        assertThatThrownBy(() -> service.startUpdate(STRANGER)).isInstanceOf(NotAuthorizedException.class);
        assertThat(cli.updates).isZero();
        assertThat(service.startUpdate(MEMBER).update().state()).isEqualTo("RUNNING");
        assertThat(cli.updates).isEqualTo(1);
    }

    private String renewalWith(Duration left) {
        cli.state = new SubscriptionCli.State("2.1.346", true, NOW.plus(left), null);
        return service.status(MEMBER).renewal();
    }

    private static final class FakeCli implements SubscriptionCli {
        private boolean configured = true;
        private State state;
        private int updates;

        @Override
        public boolean configured() {
            return configured;
        }

        @Override
        public State state() {
            if (state == null) {
                throw new ModelCallException(FailureCategory.PROVIDER_UNAVAILABLE, "provider.unreachable", "down");
            }
            return state;
        }

        @Override
        public State startUpdate() {
            State current = state();
            updates++;
            return new State(current.version(), current.signedIn(), current.loginExpiresAt(),
                    new Update(UpdateState.RUNNING, NOW, null, null, null));
        }
    }
}
