/**
 * The authentication statuses the RAiD API returns for a contributor's
 * ORCID iD. Only the ORCID updater sets them; the app only displays them.
 */
export const CONTRIBUTOR_STATUS = {
  AUTHENTICATED: "AUTHENTICATED",
  UNAUTHENTICATED: "UNAUTHENTICATED",
  AWAITING_AUTHENTICATION: "AWAITING_AUTHENTICATION",
  AUTHENTICATION_FAILED: "AUTHENTICATION_FAILED",
  AUTHENTICATION_REVOKED: "AUTHENTICATION_REVOKED",
} as const;

const STATUS_LABELS: Record<string, string> = {
  [CONTRIBUTOR_STATUS.AUTHENTICATED]: "authenticated",
  [CONTRIBUTOR_STATUS.UNAUTHENTICATED]: "unauthenticated",
  [CONTRIBUTOR_STATUS.AWAITING_AUTHENTICATION]: "awaiting authentication",
  [CONTRIBUTOR_STATUS.AUTHENTICATION_FAILED]: "authentication failed",
  [CONTRIBUTOR_STATUS.AUTHENTICATION_REVOKED]: "authentication revoked",
};

/**
 * The short, lower-case label for a contributor status, for example
 * "awaiting authentication". Returns undefined for a missing or unknown
 * status, so the caller decides what to show instead of a blank.
 */
export const contributorStatusLabel = (
  status: string | undefined | null
): string | undefined => (status ? STATUS_LABELS[status] : undefined);

export const isContributorAuthenticated = (
  status: string | undefined | null
): boolean => status === CONTRIBUTOR_STATUS.AUTHENTICATED;
