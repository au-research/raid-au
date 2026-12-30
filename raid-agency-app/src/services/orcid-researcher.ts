import { API_CONSTANTS } from "@/constants/apiConstants";

// Client for the updater endpoints the researcher pages call
// (orcid-updater/idl/orcid-updater-openapi-3.1.yaml, tag "researcher").
//
// These calls carry no credential: the invitation token in the path and the
// OAuth `state` are the protection. So requests are sent without cookies, and
// nothing here logs a token, a state or a code.

export interface Invitation {
  orcidId: string;
  raidTitle?: string | null;
  servicePointName?: string | null;
  clientName: string;
  registrationAgencyName: string;
  contactEmail: string;
  expiresAt: string;
}

export interface AuthenticationResult {
  outcome: "AUTHENTICATED" | "DECLINED";
  orcidId?: string | null;
  typedOrcidId: string;
  raidTitle?: string | null;
  servicePointName?: string | null;
  remembered: boolean;
  invitationExpiresAt: string;
}

export type ResearcherErrorCode =
  | "INVITATION_NOT_FOUND"
  | "INVITATION_USED"
  | "INVITATION_EXPIRED"
  | "INVALID_SIGN_IN_STATE"
  | "ORCID_SIGN_IN_FAILED"
  | "NOT_CONFIGURED"
  | "UNSAFE_REDIRECT"
  | "UNAVAILABLE";

export type ResearcherResult<T> =
  | { ok: true; value: T }
  | { ok: false; code: ResearcherErrorCode };

const KNOWN_CODES: readonly ResearcherErrorCode[] = [
  "INVITATION_NOT_FOUND",
  "INVITATION_USED",
  "INVITATION_EXPIRED",
  "INVALID_SIGN_IN_STATE",
  "ORCID_SIGN_IN_FAILED",
];

const ORCID_HOSTS = new Set(["orcid.org", "sandbox.orcid.org"]);

/** True only for an https URL on orcid.org or sandbox.orcid.org. */
export function isOrcidAuthorisationUrl(value: string): boolean {
  try {
    const url = new URL(value);
    return url.protocol === "https:" && ORCID_HOSTS.has(url.hostname);
  } catch {
    return false;
  }
}

/** Sends the browser to another page. A function of its own so tests can replace it. */
export function redirectTo(url: string): void {
  window.location.assign(url);
}

async function call<T>(
  path: string,
  init: RequestInit = {}
): Promise<ResearcherResult<T>> {
  const base = API_CONSTANTS.ORCID_UPDATER.BASE;
  if (!base) return { ok: false, code: "NOT_CONFIGURED" };

  try {
    const response = await fetch(`${base}${path}`, {
      ...init,
      credentials: "omit",
      referrerPolicy: "no-referrer",
      headers: { "Content-Type": "application/json", ...init.headers },
    });

    if (!response.ok) {
      const problem = (await response.json().catch(() => ({}))) as {
        code?: string;
      };
      const code = KNOWN_CODES.find((known) => known === problem.code);
      return { ok: false, code: code ?? "UNAVAILABLE" };
    }
    return { ok: true, value: (await response.json()) as T };
  } catch {
    return { ok: false, code: "UNAVAILABLE" };
  }
}

/** What the invitation page shows. Opening the link changes nothing. */
export function getInvitation(token: string) {
  return call<Invitation>(`/invitations/${encodeURIComponent(token)}`);
}

/**
 * Records the "Remember me" choice and returns ORCID's authorisation URL. The
 * URL is checked before it is returned, so a compromised or misconfigured
 * updater cannot send a researcher to another site.
 */
export async function startAuthentication(
  token: string,
  rememberMe: boolean
): Promise<ResearcherResult<string>> {
  const result = await call<{ authorisationUrl: string }>(
    `/invitations/${encodeURIComponent(token)}/authentications`,
    { method: "POST", body: JSON.stringify({ rememberMe }) }
  );
  if (!result.ok) return result;
  if (!isOrcidAuthorisationUrl(result.value.authorisationUrl)) {
    return { ok: false, code: "UNSAFE_REDIRECT" };
  }
  return { ok: true, value: result.value.authorisationUrl };
}

/** Passes ORCID's `state` and `code` or `error` to the updater, unchanged. */
export function completeAuthentication(params: {
  state: string;
  code?: string | null;
  error?: string | null;
}) {
  return call<AuthenticationResult>("/authentications", {
    method: "POST",
    body: JSON.stringify(params),
  });
}
