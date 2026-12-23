import {
  isValidInvitationEmail,
  MAX_EMAIL_LENGTH,
  usePendingInvitations,
} from "@/contributor-invitations/pending-invitations";
import { isOrcidUpdaterConfigured } from "@/services/orcid-updater";
import { detectContributorIdentifierType } from "@/utils/contributor-utils/contributor-identifier";
import { Grid, TextField } from "@mui/material";
import { useState } from "react";

/**
 * Optional email for inviting a contributor to confirm their ORCID iD
 * (RAID-977). It shows only for an ORCID iD, only inside a RAiD form, and only
 * when this environment has an ORCID updater.
 *
 * The value is held in the form's in-memory invitation store, never in the
 * form values: those become the RAiD API request, which must not carry it.
 */
export function ContributorEmailField({
  contributorId,
}: {
  contributorId: string | undefined;
}) {
  const invitations = usePendingInvitations();
  const [value, setValue] = useState(() =>
    contributorId && invitations ? invitations.get(contributorId) : ""
  );

  if (
    !invitations ||
    !contributorId ||
    !isOrcidUpdaterConfigured() ||
    detectContributorIdentifierType(contributorId) !== "orcid"
  ) {
    return null;
  }

  const hasError = value.trim() !== "" && !isValidInvitationEmail(value);

  return (
    <Grid item xs={12}>
    <TextField
      type="email"
      size="small"
      fullWidth
      label="Email (optional)"
      value={value}
      onChange={(event) => {
        setValue(event.target.value);
        invitations.set(contributorId, event.target.value);
      }}
      error={hasError}
      helperText={
        hasError
          ? "Enter a valid email address, or leave this blank."
          : "Used once to invite this contributor to confirm their ORCID iD. RAiD does not keep it."
      }
      autoComplete="off"
      inputProps={{
        maxLength: MAX_EMAIL_LENGTH,
        "data-testid": "contributor-email-input",
      }}
    />
    </Grid>
  );
}
