package dev.aegis.operations.application;

import dev.aegis.identity.application.api.MemberDirectory;
import dev.aegis.identity.application.api.MemberSummary;
import dev.aegis.notifications.application.api.NoticeDraft;
import dev.aegis.notifications.application.api.PublishNotice;
import dev.aegis.operations.application.api.AiLoginWatch;
import dev.aegis.operations.application.api.JobHealthWatch;
import dev.aegis.operations.application.ports.AiLoginSource;
import dev.aegis.operations.application.ports.AiLoginSource.AiLoginAttention;
import dev.aegis.operations.application.ports.AiLoginSource.Stage;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.IsoFields;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Publishes the AI sign-in reminders (ADR-0031). The notice deduplication keeps one notice per member, stage and end
 * date, so a renewed sign-in starts over by itself. A signed-out CLI has no end date and reminds once per week.
 */
public class AiLoginWatchService implements AiLoginWatch {
    static final String NOTICE_KIND = "AI_LOGIN_EXPIRING";
    static final Duration INTERVAL = Duration.ofHours(1);

    private final AiLoginSource login;
    private final MemberDirectory members;
    private final PublishNotice notices;
    private final Clock clock;
    private Instant lastCheck;

    public AiLoginWatchService(AiLoginSource login, MemberDirectory members, PublishNotice notices, Clock clock) {
        this.login = login;
        this.members = members;
        this.notices = notices;
        this.clock = clock;
    }

    @Override
    public synchronized void check() {
        Instant now = clock.instant();
        if (lastCheck != null && now.isBefore(lastCheck.plus(INTERVAL))) {
            return;
        }
        login.attention().ifPresent(attention -> publish(attention, now));
        lastCheck = now;
    }

    private void publish(AiLoginAttention attention, Instant now) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("stage", attention.stage().name());
        if (attention.expiresAt() != null) {
            params.put("expiresAt", attention.expiresAt().toString());
        }
        String dedupKey = "ai-login:" + attention.stage() + ":" + period(attention, now);
        for (MemberSummary member : members.listMembers(JobHealthWatch.WATCH)) {
            if (member.active()) {
                notices.publish(new NoticeDraft(member.id(), NOTICE_KIND, dedupKey, params, "STATUS", "ai-login"));
            }
        }
    }

    private static String period(AiLoginAttention attention, Instant now) {
        if (attention.stage() != Stage.SIGNED_OUT && attention.expiresAt() != null) {
            return LocalDate.ofInstant(attention.expiresAt(), ZoneOffset.UTC).toString();
        }
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        return today.get(IsoFields.WEEK_BASED_YEAR) + "-W" + today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
    }
}
