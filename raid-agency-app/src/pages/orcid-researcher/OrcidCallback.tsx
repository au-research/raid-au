import { useNoReferrer } from "@/hooks/useNoReferrer";
import {
  completeAuthentication,
  type AuthenticationResult,
  type ResearcherErrorCode,
} from "@/services/orcid-researcher";
import { Alert, CircularProgress, Stack, Typography } from "@mui/material";
import { useEffect, useRef, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { ResearcherLayout } from "./ResearcherLayout";
import { formatDateTime, RESEARCHER_ERROR_MESSAGES } from "./messages";

interface CallbackParams {
  state: string;
  code: string | null;
  error: string | null;
}

type View =
  | { kind: "empty" }
  | { kind: "loading" }
  | { kind: "result"; result: AuthenticationResult }
  | { kind: "error"; code: ResearcherErrorCode };

function readParams(search: URLSearchParams): CallbackParams | null {
  const state = search.get("state");
  const code = search.get("code");
  const error = search.get("error");
  return state && (code || error) ? { state, code, error } : null;
}

/**
 * The page ORCID sends the researcher back to (`/orcid/callback`). It passes
 * `state` and `code` or `error` to the updater, unchanged, and shows the result.
 *
 * The `state` is single use, so the call is made once. React runs effects
 * twice in development, and a second call would fail with INVALID_SIGN_IN_STATE.
 */
export function OrcidCallback() {
  useNoReferrer();
  const [search] = useSearchParams();
  // Read once: the address is cleaned below, and a re-render must not lose them.
  const [params] = useState(() => readParams(search));
  const started = useRef(false);
  const [view, setView] = useState<View>(
    params ? { kind: "loading" } : { kind: "empty" }
  );

  useEffect(() => {
    // Keep the one-time code and state out of the address bar and history.
    window.history.replaceState(window.history.state, "", window.location.pathname);

    if (!params || started.current) return;
    started.current = true;
    completeAuthentication(params).then((result) => {
      setView(
        result.ok
          ? { kind: "result", result: result.value }
          : { kind: "error", code: result.code }
      );
    });
  }, [params]);

  if (view.kind === "loading") {
    return (
      <ResearcherLayout title="Finishing sign-in">
        <CircularProgress aria-label="Finishing sign-in" />
      </ResearcherLayout>
    );
  }

  if (view.kind === "empty") {
    return (
      <ResearcherLayout title="Nothing to finish">
        <Alert severity="info" data-testid="researcher-error">
          This page is where ORCID sends you after you sign in. To start, open
          the link in your invitation email.
        </Alert>
      </ResearcherLayout>
    );
  }

  if (view.kind === "error") {
    return (
      <ResearcherLayout title="Sign-in not completed">
        <Alert severity="error" data-testid="researcher-error">
          {RESEARCHER_ERROR_MESSAGES[view.code]}
        </Alert>
      </ResearcherLayout>
    );
  }

  const { result } = view;
  if (result.outcome === "DECLINED") {
    return (
      <ResearcherLayout title="You did not give access">
        <Stack gap={2} data-testid="outcome-declined">
          <Typography>
            Nothing was changed on your ORCID record. If you change your mind,
            open the link in your invitation email again. It works until{" "}
            {formatDateTime(result.invitationExpiresAt)}.
          </Typography>
        </Stack>
      </ResearcherLayout>
    );
  }

  const differs = result.orcidId && result.orcidId !== result.typedOrcidId;
  return (
    <ResearcherLayout title="Your ORCID iD is confirmed">
      <Stack gap={2} data-testid="outcome-authenticated">
        <Typography>
          Thank you. You signed in with <strong>{result.orcidId}</strong>.
        </Typography>
        {result.raidTitle && (
          <Typography>
            <strong>RAiD:</strong> {result.raidTitle}
          </Typography>
        )}
        {result.servicePointName && (
          <Typography>
            <strong>Registered by:</strong> {result.servicePointName}
          </Typography>
        )}
        {differs && (
          <Alert severity="warning" data-testid="orcid-differs">
            The iD you signed in with ({result.orcidId}) is different from the one
            entered by the person who invited you ({result.typedOrcidId}). If
            this is unexpected, contact them.
          </Alert>
        )}
        {result.remembered && (
          <Typography variant="body2" color="text.secondary">
            As you asked, we kept a one-way fingerprint of your email address for
            future RAiDs at this registration agency.
          </Typography>
        )}
      </Stack>
    </ResearcherLayout>
  );
}
