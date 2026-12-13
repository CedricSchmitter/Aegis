import { useState } from "react";
import { useTranslation } from "react-i18next";
import { api, unwrap } from "../api/client";
import { useSession } from "../auth/SessionContext";
import { problemMessage } from "../lib/problem";
import { ErrorBox, InfoBox } from "./common";

const MAX_NAMES = 10;

/**
 * Further names documents use for the signed-in member, such as the full name or a birth name (ADR-0017). The
 * automatic classification recognizes the member by them; they carry no rights.
 */
export function KnownNamesSettings() {
  const { t } = useTranslation();
  const { member, members, refreshMembers } = useSession();
  // The directory is refreshed after each save; the session's own copy is only as new as the sign-in.
  const [names, setNames] = useState<string[]>(
    () => members.find((other) => other.id === member?.id)?.knownNames ?? member?.knownNames ?? [],
  );
  const [draft, setDraft] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const save = async (next: string[]) => {
    setBusy(true);
    setMessage(null);
    try {
      const saved = unwrap(await api.PUT("/api/members/me/names", { body: { names: next } }));
      setNames(saved.knownNames);
      setDraft("");
      setError(null);
      setMessage(t("settings.knownNames.saved"));
      await refreshMembers();
    } catch (failure) {
      setError(problemMessage(t, failure));
    } finally {
      setBusy(false);
    }
  };

  const add = () => {
    const name = draft.trim();
    if (name !== "") void save([...names, name]);
  };

  return (
    <section aria-labelledby="known-names" className="flex flex-col gap-3" data-testid="known-names-settings">
      <h2 id="known-names" className="ui-sec">
        {t("settings.knownNames.title")}
      </h2>
      <p className="text-[13px] text-text-3">{t("settings.knownNames.hint", { name: member?.displayName ?? "" })}</p>
      <ErrorBox message={error} />
      {message && <InfoBox>{message}</InfoBox>}
      {names.length === 0 ? (
        <p className="text-sm text-text-3">{t("settings.knownNames.empty")}</p>
      ) : (
        <ul className="flex flex-col border-t border-line" data-testid="known-names">
          {names.map((name) => (
            <li key={name} className="ui-row">
              <span className="ui-row-text">
                <b>{name}</b>
              </span>
              <button
                type="button"
                className="btn-ghost"
                disabled={busy}
                aria-label={t("settings.knownNames.remove", { name })}
                onClick={() => void save(names.filter((other) => other !== name))}
              >
                {t("settings.knownNames.removeShort")}
              </button>
            </li>
          ))}
        </ul>
      )}
      {names.length < MAX_NAMES && (
        <form
          className="flex flex-wrap items-end gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            add();
          }}
        >
          <label className="flex min-w-0 flex-1 flex-col gap-1 text-sm" htmlFor="known-name-draft">
            {t("settings.knownNames.add")}
            <input
              id="known-name-draft"
              className="field"
              value={draft}
              maxLength={80}
              autoComplete="off"
              placeholder={t("settings.knownNames.placeholder")}
              onChange={(event) => setDraft(event.target.value)}
            />
          </label>
          <button type="submit" className="btn-secondary" disabled={busy || draft.trim() === ""}>
            {t("settings.knownNames.addButton")}
          </button>
        </form>
      )}
    </section>
  );
}
