import { createContext, useContext } from "react";
import { z } from "zod";

// The contributor emails a minter types while editing a RAiD (RAID-977).
//
// Privacy: an email lives here, in memory, until the RAiD has been saved and
// the invitation request sent. It is deliberately NOT a form value. The form
// values become the RAiD API request body, and the RAiD API must never receive
// it. Nothing here writes to browser storage or the console.

export const MAX_EMAIL_LENGTH = 254;

const emailSchema = z.string().email().max(MAX_EMAIL_LENGTH);

export function isValidInvitationEmail(email: string): boolean {
  return emailSchema.safeParse(email.trim()).success;
}

export interface PendingInvitation {
  /** The contributor's ORCID iD as it appears on the RAiD. */
  contributorId: string;
  /** Trimmed, and valid. */
  email: string;
}

export interface PendingInvitations {
  /** Stores the email for a contributor. An empty value removes it. */
  set(contributorId: string, email: string): void;
  /** The email typed for a contributor, or an empty string. */
  get(contributorId: string): string;
  /** True when any contributor has an email that is not valid. */
  hasInvalid(): boolean;
  /** The valid entries for contributors still on the RAiD being saved. */
  forContributors(contributorIds: string[]): PendingInvitation[];
  clear(): void;
}

export function createPendingInvitations(): PendingInvitations {
  const entries = new Map<string, string>();

  return {
    set(contributorId, email) {
      const trimmed = email.trim();
      if (trimmed === "") {
        entries.delete(contributorId);
      } else {
        entries.set(contributorId, trimmed);
      }
    },
    get: (contributorId) => entries.get(contributorId) ?? "",
    hasInvalid: () =>
      [...entries.values()].some((email) => !isValidInvitationEmail(email)),
    forContributors(contributorIds) {
      const present = new Set(contributorIds);
      return [...entries]
        .filter(
          ([contributorId, email]) =>
            present.has(contributorId) && isValidInvitationEmail(email)
        )
        .map(([contributorId, email]) => ({ contributorId, email }));
    },
    clear: () => entries.clear(),
  };
}

export const PendingInvitationsContext = createContext<PendingInvitations | null>(null);

/** The store for the form being edited, or null outside a RAiD form. */
export function usePendingInvitations(): PendingInvitations | null {
  return useContext(PendingInvitationsContext);
}
