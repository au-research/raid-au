import {useErrorDialog} from "@/components/error-dialog";
import {RaidForm} from "@/components/raid-form";
import {RaidFormErrorMessage} from "@/components/raid-form-error-message";
import {RaidDto} from "@/generated/raid";
import {newRaid, raidCreateRequest} from "@/utils/data-utils";
import {Container, Stack} from "@mui/material";

import {useMutation} from "@tanstack/react-query";
import {useNavigate} from "react-router-dom";
import {useRef} from "react";
import {announceSave, handleFromIdentifier} from "@/contributor-invitations/send-invitations";
import type {PendingInvitation} from "@/contributor-invitations/pending-invitations";
import {raidService} from "@/services/raid-service.ts";
import { useSnackbar } from "@/components/snackbar/hooks/useSnackbar";
import { messages } from "@/constants/messages";

export const MintRaid = () => {
  const { openErrorDialog } = useErrorDialog();
  const navigate = useNavigate();
  const snackbar = useSnackbar();

  // Contributor emails for invitations. Held in a ref, not in the mutation
  // variables, so the query cache never keeps them. Cleared once used.
  const invitationsRef = useRef<PendingInvitation[]>([]);

  const mintMutation = useMutation({
    mutationFn: raidService.create,
    onSuccess: async (data) => {
      const resultHandle = new URL(data.identifier?.id ?? "");
      const [prefix, suffix] = resultHandle.pathname.split("/").filter(Boolean);
      const invitations = invitationsRef.current;
      invitationsRef.current = [];
      navigate(`/raids/${prefix}/${suffix}`);

      await announceSave({
        savedMessage: messages.raidCreated,
        handle: handleFromIdentifier(data.identifier?.id),
        invitations,
        openSnackbar: snackbar.openSnackbar,
      });
    },
    onError: (error: Error) => {
      invitationsRef.current = [];
      RaidFormErrorMessage(error, openErrorDialog);
    },
  });

  const handleSubmit = async (data: RaidDto, invitations: PendingInvitation[] = []) => {
    invitationsRef.current = invitations;
    mintMutation.mutate(raidCreateRequest(data));
  };

  return (
    <Container maxWidth="lg" sx={{ py: 2 }}>
      <Stack gap={2}>
        <RaidForm
          raidData={newRaid}
          onSubmit={handleSubmit}
          isSubmitting={mintMutation.isPending}
          prefix={""}
          suffix={""}
        />
      </Stack>
    </Container>
  );
};
