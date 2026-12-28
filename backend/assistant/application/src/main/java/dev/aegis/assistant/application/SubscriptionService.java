package dev.aegis.assistant.application;

import dev.aegis.assistant.application.api.SubscriptionMaintenance;
import dev.aegis.assistant.application.api.SubscriptionView;
import dev.aegis.assistant.application.api.SubscriptionView.UpdateView;
import dev.aegis.assistant.application.ports.ModelCallException;
import dev.aegis.assistant.application.ports.SubscriptionCli;
import dev.aegis.shared.Actor;
import dev.aegis.shared.HouseholdAccess;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/** Judges when the subscription's sign-in needs renewal and guards access to its CLI. */
public class SubscriptionService implements SubscriptionMaintenance {
    static final Duration DUE = Duration.ofDays(14);
    /** The provider may end a sign-in up to three days before the reported end, so the last call comes earlier. */
    static final Duration URGENT = Duration.ofDays(4);

    private final SubscriptionCli cli;
    private final HouseholdAccess access;
    private final Clock clock;

    public SubscriptionService(SubscriptionCli cli, HouseholdAccess access, Clock clock) {
        this.cli = cli;
        this.access = access;
        this.clock = clock;
    }

    @Override
    public SubscriptionView status(Actor actor) {
        access.requireReader(actor);
        return view(cli::state);
    }

    @Override
    public SubscriptionView startUpdate(Actor actor) {
        access.requireMember(actor);
        return view(cli::startUpdate);
    }

    private SubscriptionView view(Supplier<SubscriptionCli.State> source) {
        if (!cli.configured()) {
            return SubscriptionView.of(SubscriptionView.NOT_CONFIGURED);
        }
        SubscriptionCli.State state;
        try {
            state = source.get();
        } catch (ModelCallException unreadable) {
            return SubscriptionView.of(SubscriptionView.UNAVAILABLE);
        }
        String signIn = state.signedIn() == null ? SubscriptionView.UNAVAILABLE
                : state.signedIn() ? SubscriptionView.SIGNED_IN : SubscriptionView.SIGNED_OUT;
        String renewal = SubscriptionView.SIGNED_IN.equals(signIn) ? renewal(state.loginExpiresAt()) : null;
        return new SubscriptionView(signIn, state.version(), state.loginExpiresAt(), renewal, view(state.update()));
    }

    private String renewal(Instant expiresAt) {
        if (expiresAt == null) {
            return null;
        }
        Duration left = Duration.between(clock.instant(), expiresAt);
        if (left.compareTo(URGENT) <= 0) {
            return SubscriptionView.URGENT;
        }
        return left.compareTo(DUE) <= 0 ? SubscriptionView.DUE : SubscriptionView.NOT_DUE;
    }

    private static UpdateView view(SubscriptionCli.Update update) {
        return update == null ? null : new UpdateView(update.state().name(), update.startedAt(), update.finishedAt(),
                update.fromVersion(), update.toVersion());
    }
}
