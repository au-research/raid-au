import type {Breadcrumb} from "@/components/breadcrumbs-bar";
import {BreadcrumbsBar} from "@/components/breadcrumbs-bar";
import {ErrorAlertComponent} from "@/components/error-alert-component";
import {useErrorDialog} from "@/components/error-dialog";
import {RaidForm} from "@/components/raid-form";
import {RaidFormErrorMessage} from "@/components/raid-form-error-message";
import {useKeycloak} from "@/contexts/keycloak-context";
import {RaidCreateRequest, RaidDto} from "@/generated/raid";
import {Loading} from "@/pages/loading";
import {fetchServicePoints} from "@/services/service-points";
import {raidRequest} from "@/utils/data-utils";
import {
  DocumentScanner as DocumentScannerIcon,
  Edit as EditIcon,
  HistoryEdu as HistoryEduIcon,
  Home as HomeIcon,
} from "@mui/icons-material";
import {Container, Stack} from "@mui/material";
import {useMutation, useQuery} from "@tanstack/react-query";
import {useEffect, useMemo, useRef} from "react";
import {announceSave} from "@/contributor-invitations/send-invitations";
import type {PendingInvitation} from "@/contributor-invitations/pending-invitations";
import {useNavigate, useParams} from "react-router-dom";
import {raidService} from "@/services/raid-service.ts";
import { useSnackbar } from "@/components/snackbar/hooks/useSnackbar";
import {messages} from "@/constants/messages";
import { addMissingEndDate } from "./TransformResponseData";

function createEditRaidPageBreadcrumbs({
  prefix,
  suffix,
}: {
  prefix: string;
  suffix: string;
}): Breadcrumb[] {
  return [
    {
      label: "Home",
      to: "/",
      icon: <HomeIcon />,
    },
    {
      label: "RAiDs",
      to: "/raids",
      icon: <HistoryEduIcon />,
    },
    {
      label: `RAiD ${prefix}/${suffix}`,
      to: `/raids/${prefix}/${suffix}`,
      icon: <DocumentScannerIcon />,
    },
    {
      label: `Edit`,
      to: `/raids/${prefix}/${suffix}/edit`,
      icon: <EditIcon />,
    },
  ];
}

export const RaidEdit = () => {
  const { openErrorDialog } = useErrorDialog();
  const { authenticated, isInitialized, token } = useKeycloak();
  const navigate = useNavigate();
  const snackbar = useSnackbar();

  const { prefix, suffix } = useParams() as { prefix: string; suffix: string };
  if (!prefix || !suffix) {
    throw new Error("prefix and suffix are required");
  }

  const query = useQuery({
    queryKey: useMemo(() => ["editRaid", prefix, suffix], []),
    queryFn: () => raidService.fetch(`${prefix}/${suffix}`),
    enabled: isInitialized && authenticated,
  });

  const servicePointsQuery = useQuery({
    queryKey: ["service-points"],
    queryFn: () =>
      fetchServicePoints({
        token: token!,
      }),
    enabled: isInitialized && authenticated,
  });

  useEffect(() => {
    if (
      !servicePointsQuery.isLoading &&
      servicePointsQuery.data &&
      !query.isLoading &&
      query.data
    ) {
      const disabledServicePoints = servicePointsQuery.data
        .filter((servicePoint) => servicePoint.appWritesEnabled === false)
        .map((el) => el.id);

      const servicePoint = query.data.identifier.owner.servicePoint;
      if (servicePoint && disabledServicePoints.includes(servicePoint)) {
        alert(
          "Editing RAiDs on this service point is disabled. Redirecting to home page."
        );
        navigate(`/raids/${prefix}/${suffix}`);
      }
    }
  }, [
    servicePointsQuery.isLoading,
    servicePointsQuery.data,
    query.data,
    prefix,
    suffix,
    navigate,
  ]);

  // Contributor emails for invitations. Held in a ref, not in the mutation
  // variables, so the query cache never keeps them. Cleared once used.
  const invitationsRef = useRef<PendingInvitation[]>([]);

  const updateMutation = useMutation({
    mutationFn: async (raid: RaidDto) => {
      return await raidService.update(raid, `${prefix}/${suffix}`)
    },
    onSuccess: async () => {
      const invitations = invitationsRef.current;
      invitationsRef.current = [];
      navigate(`/raids/${prefix}/${suffix}`);

      await announceSave({
        savedMessage: messages.raidUpdated,
        handle: `${prefix}/${suffix}`,
        invitations,
        openSnackbar: snackbar.openSnackbar,
      });
    },
    onError: (error: Error) => {
      invitationsRef.current = [];
      RaidFormErrorMessage(error, openErrorDialog);
    },
  });

  const raidData = useMemo<RaidDto | RaidCreateRequest | undefined>(
    () => query.data ? addMissingEndDate(query.data) as RaidDto : undefined,
    [query.data]
  );

  const handleSubmit = async (data: RaidDto, invitations: PendingInvitation[] = []) => {
    invitationsRef.current = invitations;
    updateMutation.mutate(raidRequest(data));
  };

  if (query.isPending) {
    return <Loading />;
  }

  if (query.isError) {
    return <ErrorAlertComponent error="RAiD could not be fetched" />;
  }

  if (servicePointsQuery.isPending) {
    return <Loading />;
  }

  if (servicePointsQuery.isError) {
    return <ErrorAlertComponent error="Service points could not be fetched" />;
  }

  return (
    <Container
      maxWidth="lg"
      sx={{
        pb: 20,
      }}
    >
      <Stack gap={2}>
        <BreadcrumbsBar
          breadcrumbs={createEditRaidPageBreadcrumbs({
            prefix,
            suffix,
          })}
        />
        {query.isFetching ?
        (<Loading />)
        : (<RaidForm
          prefix={prefix}
          suffix={suffix}
          raidData={raidData!}
          onSubmit={handleSubmit}
          isSubmitting={updateMutation.isPending}
        />)
      }
      </Stack>
    </Container>
  );
};
