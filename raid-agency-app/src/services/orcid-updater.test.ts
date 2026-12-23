import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const fetchWithAuth = vi.fn();
let baseUrl: string | undefined = "https://orcid-updater.test.example.org/";

vi.mock("@/services/auth-service", () => ({
  authService: { fetchWithAuth: (...args: unknown[]) => fetchWithAuth(...args) },
}));

vi.mock("@/constants/apiConstants", () => ({
  API_CONSTANTS: {
    ORCID_UPDATER: {
      get BASE() {
        return baseUrl?.replace(/\/+$/, "");
      },
    },
  },
}));

import { isOrcidUpdaterConfigured, registerInvitation } from "./orcid-updater";

const request = {
  handle: "10.82841/abc123",
  contributorId: "https://orcid.org/0000-0002-1825-0097",
  email: "  researcher@example.edu ",
};

const respond = (status: number, body: unknown = {}) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });

describe("registerInvitation", () => {
  beforeEach(() => {
    baseUrl = "https://orcid-updater.test.example.org/";
    fetchWithAuth.mockReset();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("posts the handle, the iD and the trimmed email to the updater", async () => {
    fetchWithAuth.mockResolvedValue(
      respond(200, { status: "AWAITING_AUTHENTICATION", emailSent: true })
    );

    const result = await registerInvitation(request);

    expect(result).toEqual({
      ok: true,
      status: "AWAITING_AUTHENTICATION",
      emailSent: true,
    });
    const [url, options] = fetchWithAuth.mock.calls[0];
    expect(url).toBe("https://orcid-updater.test.example.org/invitations");
    expect(options.method).toBe("POST");
    expect(JSON.parse(options.body)).toEqual({
      handle: "10.82841/abc123",
      contributorId: "https://orcid.org/0000-0002-1825-0097",
      email: "researcher@example.edu",
    });
  });

  it("reports a pending invitation that sent no new email", async () => {
    fetchWithAuth.mockResolvedValue(
      respond(200, { status: "AWAITING_AUTHENTICATION", emailSent: false })
    );

    expect(await registerInvitation(request)).toEqual({
      ok: true,
      status: "AWAITING_AUTHENTICATION",
      emailSent: false,
    });
  });

  it.each([
    [400, "invalid-request"],
    [401, "unauthorised"],
    [403, "forbidden"],
    [404, "raid-not-found"],
    [422, "not-a-contributor"],
    [502, "email-delivery-failed"],
    [500, "unavailable"],
    [503, "unavailable"],
  ])("maps HTTP %i to %s", async (status, reason) => {
    fetchWithAuth.mockResolvedValue(respond(status, { code: "ANY" }));

    expect(await registerInvitation(request)).toEqual({ ok: false, reason });
  });

  it("reports the updater as unavailable when the request fails", async () => {
    fetchWithAuth.mockRejectedValue(new TypeError("Failed to fetch"));

    expect(await registerInvitation(request)).toEqual({
      ok: false,
      reason: "unavailable",
    });
  });

  it("reports the updater as unavailable when the response is not JSON", async () => {
    fetchWithAuth.mockResolvedValue(new Response("<html>", { status: 200 }));

    expect(await registerInvitation(request)).toEqual({
      ok: false,
      reason: "unavailable",
    });
  });

  it("makes no request when this environment has no updater", async () => {
    baseUrl = undefined;

    expect(isOrcidUpdaterConfigured()).toBe(false);
    expect(await registerInvitation(request)).toEqual({
      ok: false,
      reason: "not-configured",
    });
    expect(fetchWithAuth).not.toHaveBeenCalled();
  });

  it("never writes the email to the console or to browser storage", async () => {
    const consoleSpies = (["log", "info", "warn", "error", "debug"] as const).map(
      (method) => vi.spyOn(console, method).mockImplementation(() => undefined)
    );
    const setItem = vi.spyOn(Storage.prototype, "setItem");
    fetchWithAuth.mockRejectedValue(new Error("boom researcher@example.edu"));

    await registerInvitation(request);
    fetchWithAuth.mockResolvedValue(respond(502, { code: "EMAIL_DELIVERY_FAILED" }));
    await registerInvitation(request);

    for (const spy of consoleSpies) {
      expect(spy).not.toHaveBeenCalled();
    }
    expect(setItem).not.toHaveBeenCalled();
  });
});
