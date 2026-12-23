import { describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import { FormProvider, useForm } from "react-hook-form";
import { ContributorDetailsForm } from "./ContributorDetailsForm";

vi.mock("@/hooks/useResolvedContributorName", () => ({
  useResolvedContributorName: () => "Resolved Name",
}));

vi.mock("@/containers/orcid-lookup/ORCID", () => ({
  default: () => <div data-testid="orcid-lookup" />,
}));

const ORCID = "https://orcid.org/0000-0002-1825-0097";
const ISNI = "https://isni.org/isni/0000000121032683";

const contributor = (overrides: Record<string, unknown>) => ({
  id: ORCID,
  schemaUri: "https://orcid.org/",
  leader: false,
  contact: false,
  position: [],
  role: [],
  ...overrides,
});

const Harness = ({ data }: { data: ReturnType<typeof contributor>[] }) => {
  const methods = useForm({ defaultValues: { contributor: data } });
  return (
    <FormProvider {...methods}>
      <ContributorDetailsForm
        index={0}
        handleRemoveItem={() => undefined}
        // eslint-disable-next-line @typescript-eslint/no-explicit-any
        data={data as any}
      />
    </FormProvider>
  );
};

describe("ContributorDetailsForm status label", () => {
  it.each([
    ["AUTHENTICATED", "authenticated"],
    ["UNAUTHENTICATED", "unauthenticated"],
    ["AWAITING_AUTHENTICATION", "awaiting authentication"],
    ["AUTHENTICATION_FAILED", "authentication failed"],
    ["AUTHENTICATION_REVOKED", "authentication revoked"],
  ])("shows '%s' as '%s' next to a saved ORCID iD", (status, label) => {
    render(<Harness data={[contributor({ status })]} />);

    expect(screen.getByTestId("contributor-status-label")).toHaveTextContent(
      label
    );
    expect(screen.getByTestId("contributor-identifier-display")).toHaveTextContent(
      ORCID
    );
  });

  it("shows no label for a contributor that has not been saved", () => {
    render(<Harness data={[contributor({})]} />);

    expect(screen.queryByTestId("contributor-status-label")).toBeNull();
    expect(screen.getByTestId("orcid-lookup")).toBeInTheDocument();
  });

  it("shows no label for an ISNI contributor", () => {
    render(
      <Harness
        data={[
          contributor({
            id: ISNI,
            schemaUri: "https://isni.org/",
            status: "UNAUTHENTICATED",
          }),
        ]}
      />
    );

    expect(screen.queryByTestId("contributor-status-label")).toBeNull();
  });
});
