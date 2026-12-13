// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import i18n from "../i18n";
import { KnownNamesSettings } from "./KnownNamesSettings";

const api = vi.hoisted(() => ({ GET: vi.fn(), POST: vi.fn(), PUT: vi.fn(), DELETE: vi.fn() }));
vi.mock("../api/client", async (original) => ({ ...(await original<typeof import("../api/client")>()), api }));

const refreshMembers = vi.hoisted(() => vi.fn());
const member = { id: "m-lisa", username: "lisa", displayName: "Lisa", locale: "DE", kind: "PERSON", knownNames: ["Lisa Beispiel"] };
vi.mock("../auth/SessionContext", () => ({
  useSession: () => ({ member, members: [member], refreshMembers }),
}));

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

const saved = (knownNames: string[]) => ({ data: { ...member, knownNames }, response: new Response(null, { status: 200 }) });

describe("further names in the settings", () => {
  it.each([
    ["de", "Weitere Namen", "Hinzufügen", "„Lisa Beispiel“ entfernen", "Die Namen wurden gespeichert."],
    ["en", "Further names", "Add", "Remove “Lisa Beispiel”", "The names were saved."],
  ])("adds and removes the member's own names (%s)", async (language, title, add, remove, done) => {
    await i18n.changeLanguage(language);
    api.PUT.mockResolvedValueOnce(saved(["Lisa Beispiel", "Lisa Muster"])).mockResolvedValueOnce(saved(["Lisa Muster"]));
    render(<KnownNamesSettings />);

    expect(screen.getByText(title)).toBeTruthy();
    expect(screen.getByTestId("known-names").textContent).toContain("Lisa Beispiel");
    fireEvent.change(screen.getByRole("textbox"), { target: { value: "  Lisa Muster " } });
    fireEvent.click(screen.getByText(add));

    await waitFor(() => expect(screen.getByTestId("known-names").textContent).toContain("Lisa Muster"));
    expect(api.PUT).toHaveBeenCalledWith("/api/members/me/names", { body: { names: ["Lisa Beispiel", "Lisa Muster"] } });
    expect(screen.getByText(done)).toBeTruthy();
    expect(refreshMembers).toHaveBeenCalled();

    fireEvent.click(screen.getByLabelText(remove));
    await waitFor(() => expect(screen.getByTestId("known-names").textContent).not.toContain("Lisa Beispiel"));
    expect(api.PUT).toHaveBeenLastCalledWith("/api/members/me/names", { body: { names: ["Lisa Muster"] } });
  });
});
