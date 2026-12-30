import { beforeEach, describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";

const create = vi.fn();
const announceSave = vi.fn();
const navigate = vi.fn();
const openSnackbar = vi.fn();

const INVITATIONS = [
  { contributorId: "https://orcid.org/0000-0002-1825-0097", email: "researcher@example.edu" },
];

vi.mock("@/services/raid-service", () => ({
  raidService: { create: (...args: unknown[]) => create(...args) },
}));

vi.mock("@/contributor-invitations/send-invitations", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/contributor-invitations/send-invitations")>()),
  announceSave: (...args: unknown[]) => announceSave(...args),
}));

vi.mock("react-router-dom", () => ({ useNavigate: () => navigate }));
vi.mock("@/components/error-dialog", () => ({
  useErrorDialog: () => ({ openErrorDialog: vi.fn() }),
}));
vi.mock("@/components/snackbar/hooks/useSnackbar", () => ({
  useSnackbar: () => ({ openSnackbar }),
}));

// The real form needs many providers. This stand-in submits what RaidForm
// submits: the RAiD data and, separately, the invitations.
vi.mock("@/components/raid-form", () => ({
  RaidForm: ({
    onSubmit,
  }: {
    onSubmit: (data: unknown, invitations: unknown[]) => void;
  }) => (
    <>
      <button onClick={() => onSubmit({ title: [], contributor: [] }, INVITATIONS)}>
        submit with invitation
      </button>
      <button onClick={() => onSubmit({ title: [], contributor: [] }, [])}>
        submit without invitation
      </button>
    </>
  ),
}));

import { MintRaid } from "./MintRaid";

const renderPage = () =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MintRaid />
    </QueryClientProvider>
  );

describe("MintRaid invitations", () => {
  beforeEach(() => {
    create.mockReset().mockResolvedValue({
      identifier: { id: "https://raid.org/10.82841/abc123" },
    });
    announceSave.mockReset().mockResolvedValue(undefined);
    navigate.mockReset();
    openSnackbar.mockReset();
  });

  it("sends the invitations for the new RAiD's handle after the save", async () => {
    renderPage();
    fireEvent.click(screen.getByText("submit with invitation"));

    await waitFor(() => expect(announceSave).toHaveBeenCalledTimes(1));
    expect(navigate).toHaveBeenCalledWith("/raids/10.82841/abc123");
    expect(announceSave).toHaveBeenCalledWith(
      expect.objectContaining({
        handle: "10.82841/abc123",
        invitations: INVITATIONS,
      })
    );
  });

  it("does not put the email in the request sent to the RAiD API", async () => {
    renderPage();
    fireEvent.click(screen.getByText("submit with invitation"));

    await waitFor(() => expect(create).toHaveBeenCalledTimes(1));
    expect(JSON.stringify(create.mock.calls[0])).not.toContain("researcher@example.edu");
  });

  it("does not reuse one save's invitations for the next save", async () => {
    renderPage();
    fireEvent.click(screen.getByText("submit with invitation"));
    await waitFor(() => expect(announceSave).toHaveBeenCalledTimes(1));

    fireEvent.click(screen.getByText("submit without invitation"));
    await waitFor(() => expect(announceSave).toHaveBeenCalledTimes(2));

    expect(announceSave.mock.calls[1][0].invitations).toEqual([]);
  });

  it("sends no invitation when the save fails", async () => {
    create.mockRejectedValue(new Error("rejected"));
    renderPage();
    fireEvent.click(screen.getByText("submit with invitation"));

    await waitFor(() => expect(create).toHaveBeenCalled());
    expect(announceSave).not.toHaveBeenCalled();
    expect(navigate).not.toHaveBeenCalled();
  });
});
