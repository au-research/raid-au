import type { ResearcherErrorCode } from "@/services/orcid-researcher";

// Wording for the researcher pages. Provisional until RAID-977 page copy is
// approved. Researchers are not RAiD users, so it avoids jargon and tells them
// what to do next.

export const RESEARCHER_ERROR_MESSAGES: Record<ResearcherErrorCode, string> = {
  INVITATION_NOT_FOUND:
    "This invitation link is not valid. Check that you copied the whole link from the email.",
  INVITATION_USED: "This invitation has already been used.",
  INVITATION_EXPIRED:
    "This invitation has expired. Ask the person who invited you to send a new one.",
  INVALID_SIGN_IN_STATE:
    "This sign-in could not be completed. It may have expired or already been used. Open the link in your email again to start again.",
  ORCID_SIGN_IN_FAILED:
    "ORCID could not complete the sign-in. Open the link in your email again to try again.",
  NOT_CONFIGURED: "This page is not available in this environment.",
  UNSAFE_REDIRECT:
    "The sign-in could not be started because the address returned was not ORCID's. Nothing was changed.",
  UNAVAILABLE: "This service is not available right now. Try again later.",
};

export function formatDateTime(value: string): string {
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? value
    : date.toLocaleString("en-AU", { dateStyle: "long", timeStyle: "short" });
}
