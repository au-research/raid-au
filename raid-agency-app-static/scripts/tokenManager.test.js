import { describe, expect, it, vi } from "vitest";
import { TokenManager } from "./tokenManager.js";

function manager(makeRequestWithRetry) {
  return new TokenManager({
    iamEndpoint: "https://iam.test.raid.org.au",
    clientId: "static-page-client",
    clientSecret: "a-secret-value",
    makeRequestWithRetry,
  });
}

describe("TokenManager", () => {
  it("returns the access token", async () => {
    const request = vi.fn().mockResolvedValue({
      data: JSON.stringify({ access_token: "token-123", expires_in: 300 }),
    });

    await expect(manager(request).getValidToken()).resolves.toBe("token-123");
  });

  it("names the server and the client when the token request fails", async () => {
    const request = vi.fn().mockRejectedValue(
      new Error('HTTP 401: {"error":"unauthorized_client"}')
    );

    await expect(manager(request).getValidToken()).rejects.toThrow(
      "Token request to https://iam.test.raid.org.au/realms/raid/protocol/openid-connect/token " +
      "as client 'static-page-client' failed: HTTP 401"
    );
  });

  it("does not put the secret in the error", async () => {
    const request = vi.fn().mockRejectedValue(new Error("HTTP 401: nope"));

    await expect(manager(request).getValidToken()).rejects.not.toThrow(/a-secret-value/);
  });

  it("fails clearly when the response has no access token", async () => {
    const request = vi.fn().mockResolvedValue({ data: JSON.stringify({}) });

    await expect(manager(request).getValidToken()).rejects.toThrow("No access token in response");
  });
});
