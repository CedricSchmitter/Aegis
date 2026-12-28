import type { TFunction } from "i18next";
import type { AiSubscription } from "../api/types";

/** The PowerShell command that starts Anthropic's own sign-in on the server Aegis is opened from. */
export function signInCommand(host: string): string {
  return (
    "ssh -t -i $HOME\\.ssh\\aegis_ed25519 -o IdentitiesOnly=yes -o StrictHostKeyChecking=yes " +
    `-o UserKnownHostsFile=$HOME\\.ssh\\aegis_known_hosts aegis-agent@${host} "~/.local/bin/claude auth login"`
  );
}

/** What the running or latest update did; an update that found nothing newer keeps the version. */
export function updateText(t: TFunction, update: NonNullable<AiSubscription["update"]>): string {
  if (update.state === "RUNNING") return String(t("ai.subscription.updateRunning"));
  if (update.state === "FAILED") return String(t("ai.subscription.updateFailed"));
  return update.fromVersion === update.toVersion
    ? String(t("ai.subscription.upToDate", { version: update.toVersion ?? "" }))
    : String(t("ai.subscription.updated", { version: update.toVersion ?? "" }));
}
