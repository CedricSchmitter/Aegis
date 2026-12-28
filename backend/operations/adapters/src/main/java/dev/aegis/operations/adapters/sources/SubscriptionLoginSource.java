package dev.aegis.operations.adapters.sources;

import dev.aegis.assistant.application.api.SubscriptionMaintenance;
import dev.aegis.assistant.application.api.SubscriptionView;
import dev.aegis.operations.application.api.JobHealthWatch;
import dev.aegis.operations.application.ports.AiLoginSource;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The sign-in of the personal AI subscription, as the assistant context judges it. */
@Component
public class SubscriptionLoginSource implements AiLoginSource {
    private final SubscriptionMaintenance subscription;

    public SubscriptionLoginSource(SubscriptionMaintenance subscription) {
        this.subscription = subscription;
    }

    @Override
    public Optional<AiLoginAttention> attention() {
        SubscriptionView view = subscription.status(JobHealthWatch.WATCH);
        if (SubscriptionView.SIGNED_OUT.equals(view.state())) {
            return Optional.of(new AiLoginAttention(Stage.SIGNED_OUT, null));
        }
        if (SubscriptionView.URGENT.equals(view.renewal())) {
            return Optional.of(new AiLoginAttention(Stage.URGENT, view.loginExpiresAt()));
        }
        return SubscriptionView.DUE.equals(view.renewal())
                ? Optional.of(new AiLoginAttention(Stage.DUE, view.loginExpiresAt())) : Optional.empty();
    }
}
