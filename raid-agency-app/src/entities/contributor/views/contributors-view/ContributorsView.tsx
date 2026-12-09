import { DisplayCard } from "@/components/display-card";
import { NoItemsMessage } from "@/components/no-items-message";
import { ContributorItemView } from "@/entities/contributor/views/contributor-item-view";
import { Contributor } from "@/generated/raid";
import { Divider, Stack } from "@mui/material";
import { memo } from "react";

interface ContributorWithStatus extends Contributor {
  uuid: string;
  status: string;
}

const ContributorsView = memo(
  ({ data }: { data: ContributorWithStatus[] }) => {
    // Render contributors
    return (
      <DisplayCard
        data={data}
        labelPlural="Contributors"
        children={
          <>
          {data.length === 0 && <NoItemsMessage entity="contributor" />}
          <Stack gap={4} divider={<Divider />}>
            {data.map((contributor, index) => (
              <ContributorItemView
                key={contributor.uuid || contributor.id || index}
                contributor={contributor}
                i={index}
              />
            ))}
          </Stack>
          </>
        }
      />
    );
  }
);

ContributorsView.displayName = "ContributorDisplay";

export { ContributorsView };
