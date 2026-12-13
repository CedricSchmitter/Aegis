// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import i18n from "../i18n";
import { HouseAddressesSettings } from "./HouseAddressesSettings";

const api = vi.hoisted(() => ({ GET: vi.fn(), POST: vi.fn(), PUT: vi.fn(), DELETE: vi.fn() }));
vi.mock("../api/client", async (original) => ({ ...(await original<typeof import("../api/client")>()), api }));

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

const view = (addresses: string[], version: number, source = "HOUSEHOLD") => ({
  data: { addresses, source, version, changedBy: null, changedAt: null },
  response: new Response(null, { status: 200 }),
});

describe("house addresses in the settings", () => {
  it.each([
    ["de", "Hausadressen", "Hinzufügen", "„Lindenweg 12“ entfernen", "Die Adressen wurden gespeichert."],
    ["en", "House addresses", "Add", "Remove “Lindenweg 12”", "The addresses were saved."],
  ])("adds and removes addresses with the version it read (%s)", async (language, title, add, remove, done) => {
    await i18n.changeLanguage(language);
    api.GET.mockResolvedValueOnce(view(["Lindenweg 12"], 1));
    api.PUT.mockResolvedValueOnce(view(["Lindenweg 12", "Lindenweg 12, 12345 Musterstadt"], 2)).mockResolvedValueOnce(
      view(["Lindenweg 12, 12345 Musterstadt"], 3),
    );
    render(<HouseAddressesSettings />);

    expect(screen.getByText(title)).toBeTruthy();
    await waitFor(() => expect(screen.getByTestId("house-addresses").textContent).toContain("Lindenweg 12"));
    fireEvent.change(screen.getByRole("textbox"), { target: { value: " Lindenweg 12, 12345 Musterstadt " } });
    fireEvent.click(screen.getByText(add));

    await waitFor(() => expect(screen.getByText(done)).toBeTruthy());
    expect(api.PUT).toHaveBeenCalledWith("/api/house-addresses", {
      body: { addresses: ["Lindenweg 12", "Lindenweg 12, 12345 Musterstadt"], expectedVersion: 1 },
    });

    fireEvent.click(screen.getByLabelText(remove));
    await waitFor(() => expect(api.PUT).toHaveBeenCalledTimes(2));
    expect(api.PUT).toHaveBeenLastCalledWith("/api/house-addresses", {
      body: { addresses: ["Lindenweg 12, 12345 Musterstadt"], expectedVersion: 2 },
    });
  });

  it("says where configured addresses come from and that none means suggestions", async () => {
    await i18n.changeLanguage("en");
    api.GET.mockResolvedValueOnce(view(["Musterweg 1"], 0, "CONFIGURATION"));
    render(<HouseAddressesSettings />);
    expect(await screen.findByText(/come from the server setup/)).toBeTruthy();

    cleanup();
    api.GET.mockResolvedValueOnce(view([], 0, "NONE"));
    render(<HouseAddressesSettings />);
    expect(await screen.findByText(/Documents about the house stay suggestions/)).toBeTruthy();
  });

  it("reloads the current list when another member saved meanwhile", async () => {
    await i18n.changeLanguage("de");
    api.GET.mockResolvedValueOnce(view(["Lindenweg 12"], 1)).mockResolvedValueOnce(view(["Birkenallee 3"], 2));
    api.PUT.mockResolvedValueOnce({
      error: { code: "version.conflict" },
      response: new Response(null, { status: 409 }),
    });
    render(<HouseAddressesSettings />);
    await screen.findByText("Lindenweg 12");

    fireEvent.change(screen.getByRole("textbox"), { target: { value: "Lindenweg 12a" } });
    fireEvent.click(screen.getByText("Hinzufügen"));

    expect(await screen.findByText(/Jemand anderes hat die Adressen/)).toBeTruthy();
    await waitFor(() => expect(screen.getByTestId("house-addresses").textContent).toContain("Birkenallee 3"));
  });
});
