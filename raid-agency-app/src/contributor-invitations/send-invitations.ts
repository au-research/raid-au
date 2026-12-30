import {
  registerInvitation,
  type InvitationFailure,
  type InvitationResult,
} from "@/services/orcid-updater";
import type { PendingInvitation } from "./pending-invitations";

// The updater accepts only ORCID iDs written as URLs (orcid.org or the sandbox).
const ORCID_URL = /^https:\/\/(sandbox\.)?orcid\.org\/(\d{4}-\d{4}-\d{4}-\d{3}[\dX])$/;

export interface InvitationOutcome {
  contributorId: string;
  result: InvitationResult;
}

/**
 * Sends one invitation request per entry, after the RAiD has been saved.
 * Entries whose iD is not an ORCID URL are skipped. registerInvitation never
 * rejects, so one failure cannot stop the others.
 */
export async function sendInvitations(
  handle: string,
  invitations: PendingInvitation[]
): Promise<InvitationOutcome[]> {
  const eligible = invitations.filter((invitation) =>
    ORCID_URL.test(invitation.contributorId)
  );

  return Promise.all(
    eligible.map(async ({ contributorId, email }) => ({
      contributorId,
      result: await registerInvitation({ handle, contributorId, email }),
    }))
  );
}

const FAILURE_TEXT: Record<InvitationFailure, string> = {
  "not-configured": "the invitation service is unavailable",
  unavailable: "the invitation service is unavailable",
  unauthorised: "your session has expired",
  forbidden: "you cannot edit this RAiD",
  "raid-not-found": "the RAiD was not found",
  "not-a-contributor": "this iD is not a contributor on the saved RAiD",
  "invalid-request": "the email address was not accepted",
};

const plural = (count: number, singular: string, pluralForm: string) =>
  count === 1 ? singular : pluralForm;

/**
 * One sentence group telling the minter what happened to their invitations.
 * Never contains an email address. The updater queues the email and sends it
 * later, so a failed send is not known at save time: it shows afterwards as
 * the contributor's status (RAID-1092). Only errors from the call itself are
 * reported here.
 */
export function invitationNotice(
  outcomes: InvitationOutcome[]
): { text: string; hasFailures: boolean } | undefined {
  if (outcomes.length === 0) return undefined;

  const queued = outcomes.filter((o) => o.result.ok && o.result.emailQueued).length;
  const noEmail = outcomes.filter(
    (o) => o.result.ok && !o.result.emailQueued
  ).length;
  const failed = outcomes.flatMap((o) =>
    o.result.ok ? [] : [{ id: o.contributorId, reason: o.result.reason }]
  );

  const parts: string[] = [];
  if (queued > 0) {
    parts.push(
      `Invitation queued for ${queued} ${plural(queued, "contributor", "contributors")}. The status next to each iD shows whether the email was sent.`
    );
  }
  if (noEmail > 0) {
    parts.push(
      `No new email was sent to ${noEmail} ${plural(noEmail, "contributor", "contributors")} who already ${plural(noEmail, "has", "have")} a pending invitation or ${plural(noEmail, "has", "have")} authenticated.`
    );
  }
  if (failed.length > 0) {
    const detail = failed
      .map(
        ({ id, reason }) =>
          `${id.replace(/^https:\/\/(sandbox\.)?orcid\.org\//, "")}: ${FAILURE_TEXT[reason]}`
      )
      .join("; ");
    parts.push(
      `${failed.length} ${plural(failed.length, "invitation", "invitations")} could not be sent (${detail}).`
    );
  }

  return { text: parts.join(" "), hasFailures: failed.length > 0 };
}

/** The `prefix/suffix` handle from a RAiD identifier URL, or undefined. */
export function handleFromIdentifier(identifier: string | undefined): string | undefined {
  if (!identifier) return undefined;
  try {
    const [prefix, suffix] = new URL(identifier).pathname.split("/").filter(Boolean);
    return prefix && suffix ? `${prefix}/${suffix}` : undefined;
  } catch {
    return undefined;
  }
}

type OpenSnackbar = (
  content: string,
  duration?: number,
  severity?: "success" | "error" | "info"
) => void;

/**
 * Runs after a RAiD has been saved: sends the invitations the minter asked
 * for, then tells them what happened in one message. With no invitations it
 * shows the plain saved message, as before.
 */
export async function announceSave({
  savedMessage,
  handle,
  invitations,
  openSnackbar,
}: {
  savedMessage: string;
  handle: string | undefined;
  invitations: PendingInvitation[];
  openSnackbar: OpenSnackbar;
}): Promise<void> {
  const notice =
    handle && invitations.length > 0
      ? invitationNotice(await sendInvitations(handle, invitations))
      : undefined;

  if (!notice) {
    openSnackbar(savedMessage, 3000, "success");
    return;
  }
  openSnackbar(
    `${savedMessage}. ${notice.text}`,
    notice.hasFailures ? 12000 : 6000,
    notice.hasFailures ? "error" : "success"
  );
}
