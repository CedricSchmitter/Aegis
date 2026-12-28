package dev.aegis.assistant.adapters.claudecode;

import dev.aegis.assistant.application.ports.SubscriptionCli;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** The subscription CLI on the host, maintained through the host runner's {@code status} and {@code update}. */
@Component
@EnableConfigurationProperties(ClaudeCodeProperties.class)
public class HostRunnerSubscription implements SubscriptionCli {
    /** Two CLI starts of at most 20 s each in the runner, plus stopping them. */
    static final Duration TIMEOUT = Duration.ofSeconds(50);

    private final HostRunnerClient runner;

    @Autowired
    public HostRunnerSubscription(ClaudeCodeProperties properties, ObjectMapper json) {
        this(new HostRunnerClient(Path.of(properties.runnerSocket()), json));
    }

    HostRunnerSubscription(HostRunnerClient runner) {
        this.runner = runner;
    }

    @Override
    public boolean configured() {
        return runner.available();
    }

    @Override
    public State state() {
        return state(runner.maintain("status", TIMEOUT));
    }

    @Override
    public State startUpdate() {
        return state(runner.maintain("update", TIMEOUT));
    }

    private static State state(Map<?, ?> cli) {
        return new State(text(cli.get("version")), cli.get("loggedIn") instanceof Boolean signedIn ? signedIn : null,
                instant(cli.get("loginExpiresAt")),
                cli.get("update") instanceof Map<?, ?> update ? update(update) : null);
    }

    private static Update update(Map<?, ?> update) {
        UpdateState state = switch (String.valueOf(update.get("state"))) {
            case "running" -> UpdateState.RUNNING;
            case "succeeded" -> UpdateState.SUCCEEDED;
            default -> UpdateState.FAILED;
        };
        return new Update(state, instant(update.get("startedAt")), instant(update.get("finishedAt")),
                text(update.get("fromVersion")), text(update.get("toVersion")));
    }

    private static String text(Object value) {
        return value instanceof String string && !string.isBlank() ? string : null;
    }

    private static Instant instant(Object value) {
        try {
            return value instanceof String string ? Instant.parse(string) : null;
        } catch (DateTimeParseException unreadable) {
            return null;
        }
    }
}
