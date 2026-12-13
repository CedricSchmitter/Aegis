import { useCallback, useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { api, toApiError, unwrap } from "../api/client";
import type { components } from "../api/schema";
import { problemMessage } from "../lib/problem";
import { ErrorBox, InfoBox } from "./common";

type HouseAddresses = components["schemas"]["HouseAddressesDto"];

const MAX_ADDRESSES = 5;
const MAX_LENGTH = 120;

/**
 * The household's house addresses (ADR-0004): household knowledge any member maintains. The automatic classification
 * assigns a document to the house only when its quote names one of them.
 */
export function HouseAddressesSettings() {
  const { t } = useTranslation();
  const [current, setCurrent] = useState<HouseAddresses | null>(null);
  const [draft, setDraft] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      setCurrent(unwrap(await api.GET("/api/house-addresses")));
    } catch (failure) {
      setError(problemMessage(t, failure));
    }
  }, [t]);

  useEffect(() => {
    void load();
  }, [load]);

  const save = async (next: string[]) => {
    if (!current) return;
    setBusy(true);
    setMessage(null);
    try {
      const saved = unwrap(
        await api.PUT("/api/house-addresses", { body: { addresses: next, expectedVersion: current.version } }),
      );
      setCurrent(saved);
      setDraft("");
      setError(null);
      setMessage(t("settings.houseAddresses.saved"));
    } catch (failure) {
      if (toApiError(failure).code === "version.conflict") {
        setError(t("settings.houseAddresses.conflict"));
        await load();
      } else {
        setError(problemMessage(t, failure));
      }
    } finally {
      setBusy(false);
    }
  };

  const addresses = current?.addresses ?? [];
  const add = () => {
    const address = draft.trim();
    if (address !== "") void save([...addresses, address]);
  };

  return (
    <section aria-labelledby="house-addresses" className="flex flex-col gap-3" data-testid="house-addresses-settings">
      <h2 id="house-addresses" className="ui-sec">
        {t("settings.houseAddresses.title")}
      </h2>
      <p className="text-[13px] text-text-3">{t("settings.houseAddresses.hint")}</p>
      <ErrorBox message={error} />
      {message && <InfoBox>{message}</InfoBox>}
      {current?.source === "CONFIGURATION" && (
        <p className="text-[13px] text-text-3">{t("settings.houseAddresses.configured")}</p>
      )}
      {current &&
        (addresses.length === 0 ? (
          <p className="text-sm text-text-3">{t("settings.houseAddresses.empty")}</p>
        ) : (
          <ul className="flex flex-col border-t border-line" data-testid="house-addresses">
            {addresses.map((address) => (
              <li key={address} className="ui-row">
                <span className="ui-row-text">
                  <b>{address}</b>
                </span>
                <button
                  type="button"
                  className="btn-ghost"
                  disabled={busy}
                  aria-label={t("settings.houseAddresses.remove", { address })}
                  onClick={() => void save(addresses.filter((other) => other !== address))}
                >
                  {t("settings.houseAddresses.removeShort")}
                </button>
              </li>
            ))}
          </ul>
        ))}
      {current && addresses.length < MAX_ADDRESSES && (
        <form
          className="flex flex-wrap items-end gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            add();
          }}
        >
          <label className="flex min-w-0 flex-1 flex-col gap-1 text-sm" htmlFor="house-address-draft">
            {t("settings.houseAddresses.add")}
            <input
              id="house-address-draft"
              className="field"
              value={draft}
              maxLength={MAX_LENGTH}
              autoComplete="off"
              placeholder={t("settings.houseAddresses.placeholder")}
              onChange={(event) => setDraft(event.target.value)}
            />
          </label>
          <button type="submit" className="btn-secondary" disabled={busy || draft.trim() === ""}>
            {t("settings.houseAddresses.addButton")}
          </button>
        </form>
      )}
    </section>
  );
}
