import { API_CONSTANTS } from "@/constants/apiConstants";
import { authService } from "@/services/auth-service";

// Client for the RA's ORCID updater (orcid-updater/idl/orcid-updater-openapi-3.1.yaml).
//
// Privacy (RAID-977): the contributor's email goes to the updater and nowhere
// else. This module never logs the request, the response or any error object,
// and it keeps nothing after the call returns.

export type InvitationFailure =
  | "not-configured"
  | "unauthorised"
  | "forbidden"
  | "raid-not-found"
  | "not-a-contributor"
  | "invalid-request"
  | "email-delivery-failed"
  | "unavailable";

export type InvitationResult =
  | { ok: true; status: string; emailSent: boolean }
  | { ok: false; reason: InvitationFailure };

export interface InvitationRequest {
  /** RAiD handle as `prefix/suffix`. */
  handle: string;
  /** The contributor's ORCID iD as a URL. */
  contributorId: string;
  /** Trimmed before sending. */
  email: string;
}

/** True when this environment's app-config.json names an updater. */
export function isOrcidUpdaterConfigured(): boolean {
  try {
    return Boolean(API_CONSTANTS.ORCID_UPDATER.BASE);
  } catch {
    // Runtime config not initialised (for example in a unit test).
    return false;
  }
}

function failureForStatus(status: number): InvitationFailure {
  switch (status) {
    case 400:
      return "invalid-request";
    case 401:
      return "unauthorised";
    case 403:
      return "forbidden";
    case 404:
      return "raid-not-found";
    case 422:
      return "not-a-contributor";
    case 502:
      return "email-delivery-failed";
    default:
      return "unavailable";
  }
}

/**
 * Asks the updater to invite a contributor to authenticate their ORCID iD.
 * Call it after the RAiD has been saved, with the minter's access token
 * (attached by authService).
 */
export async function registerInvitation(
  request: InvitationRequest
): Promise<InvitationResult> {
  const base = isOrcidUpdaterConfigured()
    ? API_CONSTANTS.ORCID_UPDATER.BASE
    : undefined;
  if (!base) {
    return { ok: false, reason: "not-configured" };
  }

  try {
    const response = await authService.fetchWithAuth(`${base}/invitations`, {
      method: "POST",
      body: JSON.stringify({
        handle: request.handle,
        contributorId: request.contributorId,
        email: request.email.trim(),
      }),
    });

    if (!response.ok) {
      return { ok: false, reason: failureForStatus(response.status) };
    }

    const body = (await response.json()) as {
      status?: string;
      emailSent?: boolean;
    };
    return {
      ok: true,
      status: body.status ?? "",
      emailSent: body.emailSent === true,
    };
  } catch {
    // Network failure, token refresh failure or an unreadable body. The error
    // is deliberately dropped: nothing in it is useful to the minter.
    return { ok: false, reason: "unavailable" };
  }
}
