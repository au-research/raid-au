import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

let baseUrl: string | undefined = "https://orcid-updater.test.example.org";
vi.mock("@/constants/apiConstants", () => ({
  API_CONSTANTS: {
    ORCID_UPDATER: {
      get BASE() {
        return baseUrl;
      },
    },
  },
}));

import {
  completeAuthentication,
  getInvitation,
  isOrcidAuthorisationUrl,
  startAuthentication,
} from "./orcid-researcher";

const fetchMock = vi.fn();

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/problem+json" },
  });

describe("isOrcidAuthorisationUrl", () => {
  it.each([
    "https://orcid.org/oauth/authorize?client_id=APP-1&state=x",
    "https://sandbox.orcid.org/oauth/authorize?client_id=APP-1",
  ])("accepts %s", (url) => expect(isOrcidAuthorisationUrl(url)).toBe(true));

  it.each([
    "http://orcid.org/oauth/authorize",
    "https://orcid.org.evil.example/oauth/authorize",
    "https://evil.example/?u=https://orcid.org/",
    "https://xorcid.org/oauth/authorize",
    "javascript:alert(1)",
    "//orcid.org/oauth/authorize",
    "not a url",
    "",
  ])("rejects %s", (url) => expect(isOrcidAuthorisationUrl(url)).toBe(false));
});

describe("researcher client", () => {
  beforeEach(() => {
    baseUrl = "https://orcid-updater.test.example.org";
    fetchMock.mockReset();
    vi.stubGlobal("fetch", fetchMock);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("reads an invitation, with no credentials and no referrer", async () => {
    fetchMock.mockResolvedValue(json(200, { clientName: "RAiD AU" }));

    const result = await getInvitation("tok/en+1");

    expect(result).toEqual({ ok: true, value: { clientName: "RAiD AU" } });
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe(
      "https://orcid-updater.test.example.org/invitations/tok%2Fen%2B1"
    );
    expect(init.credentials).toBe("omit");
    expect(init.referrerPolicy).toBe("no-referrer");
    expect(init.headers.Authorization).toBeUndefined();
  });

  it.each([
    [404, "INVITATION_NOT_FOUND", "INVITATION_NOT_FOUND"],
    [410, "INVITATION_USED", "INVITATION_USED"],
    [410, "INVITATION_EXPIRED", "INVITATION_EXPIRED"],
    [400, "INVALID_SIGN_IN_STATE", "INVALID_SIGN_IN_STATE"],
    [502, "ORCID_SIGN_IN_FAILED", "ORCID_SIGN_IN_FAILED"],
    [500, "SOMETHING_NEW", "UNAVAILABLE"],
    [500, undefined, "UNAVAILABLE"],
  ])("maps HTTP %i with code %s to %s", async (status, code, expected) => {
    fetchMock.mockResolvedValue(json(status, { title: "x", status, code }));

    expect(await getInvitation("t")).toEqual({ ok: false, code: expected });
  });

  it("reports the service as unavailable when the request fails", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    expect(await getInvitation("t")).toEqual({ ok: false, code: "UNAVAILABLE" });
  });

  it("makes no request when this environment has no updater", async () => {
    baseUrl = undefined;

    expect(await getInvitation("t")).toEqual({ ok: false, code: "NOT_CONFIGURED" });
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("starts authentication with the Remember me choice", async () => {
    fetchMock.mockResolvedValue(
      json(200, { authorisationUrl: "https://orcid.org/oauth/authorize?state=s" })
    );

    const result = await startAuthentication("tok", true);

    expect(result).toEqual({
      ok: true,
      value: "https://orcid.org/oauth/authorize?state=s",
    });
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe(
      "https://orcid-updater.test.example.org/invitations/tok/authentications"
    );
    expect(init.method).toBe("POST");
    expect(JSON.parse(init.body)).toEqual({ rememberMe: true });
  });

  it("refuses an authorisation URL that is not ORCID's", async () => {
    fetchMock.mockResolvedValue(
      json(200, { authorisationUrl: "https://evil.example/oauth/authorize" })
    );

    expect(await startAuthentication("tok", false)).toEqual({
      ok: false,
      code: "UNSAFE_REDIRECT",
    });
  });

  it("passes state, code and error to the updater unchanged", async () => {
    fetchMock.mockResolvedValue(json(200, { outcome: "DECLINED" }));

    await completeAuthentication({ state: "s1", code: null, error: "access_denied" });

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe("https://orcid-updater.test.example.org/authentications");
    expect(JSON.parse(init.body)).toEqual({
      state: "s1",
      code: null,
      error: "access_denied",
    });
  });

  it("never writes tokens, states or codes to the console", async () => {
    const spies = (["log", "info", "warn", "error", "debug"] as const).map(
      (method) => vi.spyOn(console, method).mockImplementation(() => undefined)
    );
    fetchMock.mockRejectedValueOnce(new Error("boom tok-secret"));
    await getInvitation("tok-secret");
    fetchMock.mockResolvedValueOnce(json(400, { code: "INVALID_SIGN_IN_STATE" }));
    await completeAuthentication({ state: "state-secret", code: "code-secret" });

    for (const spy of spies) expect(spy).not.toHaveBeenCalled();
  });
});
