import { beforeEach, describe, expect, it, vi } from "vitest";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { useEffect } from "react";
import { FormProvider, useForm, type UseFormReturn } from "react-hook-form";
import {
  createPendingInvitations,
  type PendingInvitations,
} from "@/contributor-invitations/pending-invitations";
import { PendingInvitationsProvider } from "@/contributor-invitations/PendingInvitationsProvider";
import { ContributorDetailsForm } from "../contributor-details-form";

let updaterConfigured = true;
vi.mock("@/services/orcid-updater", () => ({
  isOrcidUpdaterConfigured: () => updaterConfigured,
}));

vi.mock("@/hooks/useResolvedContributorName", () => ({
  useResolvedContributorName: () => "Resolved Name",
}));

vi.mock("@/containers/orcid-lookup/ORCID", () => ({
  default: () => <div data-testid="orcid-lookup" />,
}));

const ORCID = "https://orcid.org/0000-0002-1825-0097";
const OTHER_ORCID = "https://orcid.org/0000-0001-5109-3700";
const ISNI = "https://isni.org/isni/0000000121032683";
const EMAIL = "researcher@example.edu";

const row = (id: string | undefined, extra: Record<string, unknown> = {}) => ({
  id,
  schemaUri: "https://orcid.org/",
  leader: false,
  contact: false,
  position: [],
  role: [],
  ...extra,
});

// Filled by the harness so a test can read and change the form values.
const captured: {
  form?: UseFormReturn<{ contributor: ReturnType<typeof row>[] }>;
} = {};
const currentForm = () => captured.form!;

const Harness = ({
  data,
  store,
}: {
  data: ReturnType<typeof row>[];
  store: PendingInvitations | null;
}) => {
  const form = useForm({ defaultValues: { contributor: data } });
  useEffect(() => {
    captured.form = form;
  });
  const content = (
    <FormProvider {...form}>
      <ContributorDetailsForm
        index={0}
        handleRemoveItem={() => undefined}
        // eslint-disable-next-line @typescript-eslint/no-explicit-any
        data={data as any}
      />
    </FormProvider>
  );
  return store ? (
    <PendingInvitationsProvider value={store}>{content}</PendingInvitationsProvider>
  ) : (
    content
  );
};

const typeEmail = (value: string) =>
  fireEvent.change(screen.getByTestId("contributor-email-input"), {
    target: { value },
  });

describe("ContributorEmailField", () => {
  beforeEach(() => {
    updaterConfigured = true;
  });

  it("appears for an ORCID iD and keeps the email in the invitation store", () => {
    const store = createPendingInvitations();
    render(<Harness data={[row(ORCID)]} store={store} />);

    typeEmail(`  ${EMAIL} `);

    expect(store.get(ORCID)).toBe(EMAIL);
  });

  it("never puts the email into the form values that become the RAiD request", () => {
    const store = createPendingInvitations();
    render(<Harness data={[row(ORCID)]} store={store} />);

    typeEmail(EMAIL);

    expect(JSON.stringify(currentForm().getValues())).not.toContain(EMAIL);
    expect(JSON.stringify(currentForm().getValues())).not.toContain("email");
  });

  it("appears for a saved contributor too, beside the status label", () => {
    render(
      <Harness
        data={[row(ORCID, { status: "AWAITING_AUTHENTICATION" })]}
        store={createPendingInvitations()}
      />
    );

    expect(screen.getByTestId("contributor-email-input")).toBeInTheDocument();
    expect(screen.getByTestId("contributor-status-label")).toBeInTheDocument();
  });

  it("is hidden when there is no iD yet", () => {
    render(<Harness data={[row(undefined)]} store={createPendingInvitations()} />);

    expect(screen.queryByTestId("contributor-email-input")).toBeNull();
  });

  it("is hidden for an ISNI contributor", () => {
    render(
      <Harness
        data={[row(ISNI, { schemaUri: "https://isni.org/" })]}
        store={createPendingInvitations()}
      />
    );

    expect(screen.queryByTestId("contributor-email-input")).toBeNull();
  });

  it("is hidden when this environment has no ORCID updater", () => {
    updaterConfigured = false;
    render(<Harness data={[row(ORCID)]} store={createPendingInvitations()} />);

    expect(screen.queryByTestId("contributor-email-input")).toBeNull();
  });

  it("is hidden outside a RAiD form", () => {
    render(<Harness data={[row(ORCID)]} store={null} />);

    expect(screen.queryByTestId("contributor-email-input")).toBeNull();
  });

  it("shows a message for an invalid email and stops sending it", () => {
    const store = createPendingInvitations();
    render(<Harness data={[row(ORCID)]} store={store} />);

    typeEmail("not-an-email");

    expect(
      screen.getByText("Enter a valid email address, or leave this blank.")
    ).toBeInTheDocument();
    expect(store.hasInvalid()).toBe(true);
    expect(store.forContributors([ORCID])).toEqual([]);
  });

  it("starts empty again when the iD is corrected", () => {
    const store = createPendingInvitations();
    render(<Harness data={[row(ORCID)]} store={store} />);
    typeEmail(EMAIL);

    act(() => currentForm().setValue("contributor.0.id", OTHER_ORCID));

    expect(screen.getByTestId("contributor-email-input")).toHaveValue("");
    // The email typed for the old iD is not carried over to the new one.
    expect(store.get(OTHER_ORCID)).toBe("");
  });

  it("never writes the email to browser storage", () => {
    const setItem = vi.spyOn(Storage.prototype, "setItem");
    render(<Harness data={[row(ORCID)]} store={createPendingInvitations()} />);

    typeEmail(EMAIL);

    expect(setItem).not.toHaveBeenCalled();
  });
});
