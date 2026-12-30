import { useNoReferrer } from "@/hooks/useNoReferrer";
import {
  getInvitation,
  redirectTo,
  startAuthentication,
  type Invitation,
  type ResearcherErrorCode,
} from "@/services/orcid-researcher";
import {
  Alert,
  Button,
  Checkbox,
  CircularProgress,
  FormControlLabel,
  Stack,
  Typography,
} from "@mui/material";
import { useEffect, useState } from "react";
import { useParams } from "react-router-dom";
import { ResearcherLayout } from "./ResearcherLayout";
import { formatDateTime, RESEARCHER_ERROR_MESSAGES } from "./messages";

type View =
  | { kind: "loading" }
  | { kind: "ready"; invitation: Invitation }
  | { kind: "error"; code: ResearcherErrorCode };

/**
 * The page behind the link in an invitation email (`/invitations/:token`).
 * Opening it changes nothing. The researcher chooses whether to authenticate.
 */
export function OrcidInvitation() {
  useNoReferrer();
  const { token = "" } = useParams();
  const [view, setView] = useState<View>({ kind: "loading" });
  const [rememberMe, setRememberMe] = useState(false);
  const [starting, setStarting] = useState(false);
  const [startError, setStartError] = useState<ResearcherErrorCode | null>(null);

  useEffect(() => {
    let current = true;
    getInvitation(token).then((result) => {
      if (!current) return;
      setView(
        result.ok
          ? { kind: "ready", invitation: result.value }
          : { kind: "error", code: result.code }
      );
    });
    return () => {
      current = false;
    };
  }, [token]);

  const authenticate = async () => {
    setStarting(true);
    setStartError(null);
    const result = await startAuthentication(token, rememberMe);
    if (result.ok) {
      redirectTo(result.value);
      return;
    }
    setStarting(false);
    setStartError(result.code);
  };

  if (view.kind === "loading") {
    return (
      <ResearcherLayout title="Confirm your ORCID iD">
        <CircularProgress aria-label="Loading invitation" />
      </ResearcherLayout>
    );
  }

  if (view.kind === "error") {
    return (
      <ResearcherLayout title="Confirm your ORCID iD">
        <Alert severity="error" data-testid="researcher-error">
          {RESEARCHER_ERROR_MESSAGES[view.code]}
        </Alert>
      </ResearcherLayout>
    );
  }

  const { invitation } = view;
  return (
    <ResearcherLayout title="Confirm your ORCID iD">
      <Stack gap={2}>
        <Typography>
          You have been named on a RAiD (Research Activity Identifier), a
          persistent identifier for a research project.
        </Typography>

        <Stack data-testid="invitation-details">
          {invitation.raidTitle && (
            <Typography>
              <strong>RAiD:</strong> {invitation.raidTitle}
            </Typography>
          )}
          {invitation.servicePointName && (
            <Typography>
              <strong>Registered by:</strong> {invitation.servicePointName}
            </Typography>
          )}
          <Typography>
            <strong>ORCID iD entered:</strong> {invitation.orcidId}
          </Typography>
          <Typography>
            <strong>This link works until:</strong>{" "}
            {formatDateTime(invitation.expiresAt)}
          </Typography>
        </Stack>

        <Typography>
          If you continue, ORCID will ask you to sign in and to let{" "}
          <strong>{invitation.clientName}</strong> read the information in your
          ORCID record that is visible to trusted parties, and add and update
          RAiD entries in the activities section of your record. This lets RAiDs
          you are named on appear on your ORCID record, with your consent.
        </Typography>

        <FormControlLabel
          control={
            <Checkbox
              checked={rememberMe}
              onChange={(event) => setRememberMe(event.target.checked)}
            />
          }
          label="Remember me for future RAiDs at this registration agency"
        />
        <Typography variant="body2" color="text.secondary">
          If you tick this, we keep a one-way fingerprint of your email address,
          not the address itself, so future RAiDs that name you do not need
          another email.
        </Typography>

        {startError && (
          <Alert severity="error" data-testid="researcher-error">
            {RESEARCHER_ERROR_MESSAGES[startError]}
          </Alert>
        )}

        <Button
          variant="contained"
          onClick={authenticate}
          disabled={starting}
          data-testid="authenticate-with-orcid"
        >
          {starting ? "Opening ORCID..." : "Authenticate with ORCID"}
        </Button>

        <Typography variant="body2" color="text.secondary">
          To ask a question, check that this invitation is genuine, or ask for
          your stored data to be deleted, contact{" "}
          {invitation.registrationAgencyName} at {invitation.contactEmail}.
        </Typography>
      </Stack>
    </ResearcherLayout>
  );
}
