// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { AiSubscription } from "../api/types";
import i18n from "../i18n";
import { SubscriptionSection } from "./SubscriptionSection";

const api = vi.hoisted(() => ({ GET: vi.fn(), POST: vi.fn() }));
vi.mock("../api/client", async (original) => ({ ...(await original<typeof import("../api/client")>()), api }));

const ok = (data: unknown) => ({ data, response: new Response(null, { status: 200 }) });
const subscription = (fields: Partial<AiSubscription> = {}): AiSubscription => ({
  state: "SIGNED_IN",
  version: "2.1.346",
  loginExpiresAt: "2027-01-09T06:24:58Z",
  renewal: "NOT_DUE",
  update: null,
  ...fields,
});

beforeEach(async () => {
  await i18n.changeLanguage("de");
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.resetAllMocks();
});

describe("Claude subscription on the status page", () => {
  it("shows when the sign-in ends and opens the renewal steps only when they are due", async () => {
    api.GET.mockResolvedValueOnce(ok(subscription()));
    const { unmount } = render(<SubscriptionSection />);
    expect((await screen.findByTestId("ai-sign-in")).textContent).toContain("09.01.2027");
    expect(screen.getByText("Neu anmelden").closest("details")?.open).toBe(false);
    unmount();

    api.GET.mockResolvedValueOnce(ok(subscription({ renewal: "DUE" })));
    render(<SubscriptionSection />);
    expect((await screen.findByTestId("ai-sign-in")).className).toContain("text-action");
    expect(screen.getByText("Neu anmelden").closest("details")?.open).toBe(true);
    expect(screen.getByTestId("ai-sign-in-command").textContent).toContain(
      'aegis-agent@localhost "~/.local/bin/claude auth login"',
    );
  });

  it("follows a started update until its result is known", async () => {
    const running = { state: "RUNNING" as const, startedAt: "2026-12-28T12:00:00Z", finishedAt: null, fromVersion: null, toVersion: null };
    api.GET.mockResolvedValueOnce(ok(subscription()));
    api.POST.mockResolvedValueOnce(ok(subscription({ update: running })));
    render(<SubscriptionSection />);
    await screen.findByTestId("ai-sign-in");

    vi.useFakeTimers({ shouldAdvanceTime: true });
    api.GET.mockResolvedValue(
      ok(subscription({ version: "2.1.400", update: { ...running, state: "SUCCEEDED", fromVersion: "2.1.346", toVersion: "2.1.400" } })),
    );
    fireEvent.click(screen.getByTestId("ai-cli-update"));
    await waitFor(() => expect(screen.getByTestId("ai-cli-update").textContent).toBe("Wird aktualisiert …"));
    expect((screen.getByTestId("ai-cli-update") as HTMLButtonElement).disabled).toBe(true);
    expect(api.POST).toHaveBeenCalledExactlyOnceWith("/api/ai/subscription/update");

    await vi.advanceTimersByTimeAsync(3000);
    await waitFor(() => expect(screen.getByTestId("ai-cli-update-state").textContent).toContain("2.1.400"));
    expect((screen.getByTestId("ai-cli-update") as HTMLButtonElement).disabled).toBe(false);
  });

  it("stays hidden without a subscription and offers no update while the CLI is unreachable", async () => {
    api.GET.mockResolvedValueOnce(ok(subscription({ state: "NOT_CONFIGURED" })));
    const { container, unmount } = render(<SubscriptionSection />);
    await waitFor(() => expect(api.GET).toHaveBeenCalled());
    expect(container.textContent).toBe("");
    unmount();

    api.GET.mockResolvedValueOnce(ok(subscription({ state: "UNAVAILABLE", version: null, loginExpiresAt: null, renewal: null })));
    render(<SubscriptionSection />);
    expect(((await screen.findByTestId("ai-cli-update")) as HTMLButtonElement).disabled).toBe(true);
  });
});
