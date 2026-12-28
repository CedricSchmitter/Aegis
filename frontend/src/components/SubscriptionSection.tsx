import { useCallback, useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { api, unwrap } from "../api/client";
import type { AiSubscription } from "../api/types";
import { formatDate } from "../lib/format";
import { problemMessage } from "../lib/problem";
import { signInCommand, updateText } from "../lib/subscription";
import { ErrorBox, InfoBox } from "./common";

const POLL_MS = 3000;

/**
 * The Claude CLI behind the personal subscription: when its sign-in ends, how to renew it, and the update that brings
 * the newest models. Signing in stays on the server in Anthropic's own flow, so only the command is shown.
 */
export function SubscriptionSection() {
  const { t, i18n } = useTranslation();
  const [subscription, setSubscription] = useState<AiSubscription | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [copied, setCopied] = useState(false);

  const load = useCallback(async () => {
    try {
      setSubscription(unwrap(await api.GET("/api/ai/subscription")));
      setError(null);
    } catch (failure) {
      setError(problemMessage(t, failure));
    }
  }, [t]);

  useEffect(() => {
    void load();
  }, [load]);

  const updating = subscription?.update?.state === "RUNNING";
  useEffect(() => {
    if (!updating) return;
    const timer = window.setInterval(() => void load(), POLL_MS);
    return () => window.clearInterval(timer);
  }, [updating, load]);

  const update = async () => {
    setBusy(true);
    try {
      setSubscription(unwrap(await api.POST("/api/ai/subscription/update")));
      setError(null);
    } catch (failure) {
      setError(problemMessage(t, failure));
    } finally {
      setBusy(false);
    }
  };

  const command = signInCommand(window.location.hostname);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(command);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  };

  if (!subscription && !error) return null;
  if (subscription?.state === "NOT_CONFIGURED") return null;

  const signedOut = subscription?.state === "SIGNED_OUT";
  const renew = signedOut || subscription?.renewal === "DUE" || subscription?.renewal === "URGENT";
  const tone = signedOut || subscription?.renewal === "URGENT" ? "text-danger" : renew ? "text-action" : undefined;
  const latest = subscription?.update;

  return (
    <section aria-labelledby="ai-subscription" className="flex flex-col gap-2" data-testid="ai-subscription">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 id="ai-subscription" className="ui-sec">
          {t("ai.subscription.title")}
        </h3>
        <button
          type="button"
          className="btn-secondary"
          onClick={() => void update()}
          disabled={busy || updating || !subscription || subscription.state === "UNAVAILABLE"}
          data-testid="ai-cli-update"
        >
          {updating ? t("ai.subscription.updating") : t("ai.subscription.update")}
        </button>
      </div>
      <ErrorBox message={error} />
      {latest && (
        <div aria-live="polite" data-testid="ai-cli-update-state">
          {latest.state === "FAILED" ? <ErrorBox message={updateText(t, latest)} /> : <InfoBox>{updateText(t, latest)}</InfoBox>}
        </div>
      )}
      {subscription && (
        <div className="card flex flex-col gap-2 text-sm text-text-2">
          <p className={tone} data-testid="ai-sign-in">
            {subscription.state === "SIGNED_IN"
              ? subscription.loginExpiresAt
                ? t("ai.subscription.signedInUntil", { date: formatDate(subscription.loginExpiresAt, i18n.language) })
                : t("ai.subscription.signedIn")
              : t(`ai.subscription.state.${subscription.state}`)}
          </p>
          {subscription.version && <p>{t("ai.subscription.version", { version: subscription.version })}</p>}
          <p className="text-xs text-text-3">{t("ai.subscription.updateHint")}</p>
          <details open={renew}>
            <summary>{t("ai.subscription.renewTitle")}</summary>
            <div className="flex flex-col gap-2 pt-2">
              <p>{t("ai.subscription.renewSteps")}</p>
              <code className="block break-all font-mono text-xs" data-testid="ai-sign-in-command">
                {command}
              </code>
              <div>
                <button type="button" className="btn-secondary" onClick={() => void copy()}>
                  {copied ? t("ai.subscription.copied") : t("ai.subscription.copy")}
                </button>
              </div>
            </div>
          </details>
        </div>
      )}
    </section>
  );
}
