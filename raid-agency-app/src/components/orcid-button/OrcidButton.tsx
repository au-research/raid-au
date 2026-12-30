import { Contributor } from "@/generated/raid";
import {
  contributorStatusLabel,
  isContributorAuthenticated,
} from "@/utils/contributor-utils/contributor-status";
import { Button } from "@mui/material";

interface ContributorWithStatus extends Contributor {
  uuid: string;
  status: string;
}

export function OrcidButton({
  contributor,
}: {
  contributor: ContributorWithStatus;
}) {
  const isAuthenticated = isContributorAuthenticated(contributor.status);
  const statusLabel = contributorStatusLabel(contributor.status);

  // The iD always shows. A status other than AUTHENTICATED is added after it,
  // and a missing or unrecognised status leaves the iD on its own rather than
  // an empty button.
  const buttonLabel =
    !isAuthenticated && statusLabel
      ? `${contributor.id} (${statusLabel})`
      : (contributor.id ?? "");

  return (
    <Button
      variant="contained"
      color="inherit"
      href={contributor.id ? `${contributor.id}` : ""}
      target="_blank"
      startIcon={
        <img
          src={
            isAuthenticated
              ? "/orcid-authenticated.svg"
              : "/orcid-unauthenticated.svg"
          }
          alt={isAuthenticated ? "authenticated" : "unauthenticated"}
          height={24}
          width="auto"
        />
      }
      sx={{ textTransform: "none" }}
    >
      {buttonLabel}
    </Button>
  );
}
