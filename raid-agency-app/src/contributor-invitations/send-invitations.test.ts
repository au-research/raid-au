import { beforeEach, describe, expect, it, vi } from "vitest";

const registerInvitation = vi.fn();
vi.mock("@/services/orcid-updater", () => ({
  registerInvitation: (...args: unknown[]) => registerInvitation(...args),
}));

import {
  announceSave,
  handleFromIdentifier,
  invitationNotice,
  sendInvitations,
} from "./send-invitations";

const A = "https://orcid.org/0000-0002-1825-0097";
const B = "https://sandbox.orcid.org/0000-0001-5109-3700";

const ok = (emailQueued = true) => ({
  ok: true as const,
  status: "AWAITING_AUTHENTICATION",
  emailQueued,
});

describe("sendInvitations", () => {
  beforeEach(() => registerInvitation.mockReset());

  it("sends one request per ORCID entry with the handle", async () => {
    registerInvitation.mockResolvedValue(ok());

    const outcomes = await sendInvitations("10.82841/abc", [
      { contributorId: A, email: "a@example.edu" },
      { contributorId: B, email: "b@example.edu" },
    ]);

    expect(registerInvitation).toHaveBeenCalledTimes(2);
    expect(registerInvitation).toHaveBeenCalledWith({
      handle: "10.82841/abc",
      contributorId: A,
      email: "a@example.edu",
    });
    expect(outcomes.map((o) => o.contributorId)).toEqual([A, B]);
  });

  it("skips an iD that is not an ORCID URL", async () => {
    registerInvitation.mockResolvedValue(ok());

    const outcomes = await sendInvitations("10.82841/abc", [
      { contributorId: "https://isni.org/isni/0000000121032683", email: "a@example.edu" },
      { contributorId: "0000-0002-1825-0097", email: "b@example.edu" },
    ]);

    expect(outcomes).toEqual([]);
    expect(registerInvitation).not.toHaveBeenCalled();
  });

  it("keeps going when one invitation fails", async () => {
    registerInvitation
      .mockResolvedValueOnce({ ok: false, reason: "forbidden" })
      .mockResolvedValueOnce(ok());

    const outcomes = await sendInvitations("10.82841/abc", [
      { contributorId: A, email: "a@example.edu" },
      { contributorId: B, email: "b@example.edu" },
    ]);

    expect(outcomes.map((o) => o.result.ok)).toEqual([false, true]);
  });
});

describe("invitationNotice", () => {
  it("has nothing to say without outcomes", () => {
    expect(invitationNotice([])).toBeUndefined();
  });

  it("reports sent invitations", () => {
    const notice = invitationNotice([
      { contributorId: A, result: ok() },
      { contributorId: B, result: ok() },
    ]);

    expect(notice).toEqual({
      text: "Invitation queued for 2 contributors. The status next to each iD shows whether the email was sent.",
      hasFailures: false,
    });
  });

  it("reports a contributor who was already invited", () => {
    const notice = invitationNotice([{ contributorId: A, result: ok(false) }]);

    expect(notice?.text).toBe(
      "No new email was sent to 1 contributor who already has a pending invitation or has authenticated."
    );
    expect(notice?.hasFailures).toBe(false);
  });

  it("names each failure by iD and reason, and never an email", () => {
    const notice = invitationNotice([
      { contributorId: A, result: { ok: false, reason: "not-a-contributor" } },
      { contributorId: B, result: { ok: false, reason: "forbidden" } },
    ]);

    expect(notice?.hasFailures).toBe(true);
    expect(notice?.text).toBe(
      "2 invitations could not be sent (0000-0002-1825-0097: this iD is not a contributor on the saved RAiD; 0000-0001-5109-3700: you cannot edit this RAiD)."
    );
    expect(notice?.text).not.toContain("@");
  });

  it("combines sent and failed in one message", () => {
    const notice = invitationNotice([
      { contributorId: A, result: ok() },
      { contributorId: B, result: { ok: false, reason: "unavailable" } },
    ]);

    expect(notice?.text).toContain("Invitation queued for 1 contributor.");
    expect(notice?.text).toContain("1 invitation could not be sent");
  });
});

describe("handleFromIdentifier", () => {
  it("reads prefix and suffix from a RAiD URL", () => {
    expect(handleFromIdentifier("https://raid.org/10.82841/abc123")).toBe(
      "10.82841/abc123"
    );
  });

  it.each([undefined, "", "not a url", "https://raid.org/only-one"])(
    "returns undefined for %s",
    (identifier) => expect(handleFromIdentifier(identifier)).toBeUndefined()
  );
});

describe("announceSave", () => {
  const openSnackbar = vi.fn();

  beforeEach(() => {
    registerInvitation.mockReset();
    openSnackbar.mockReset();
  });

  it("shows the plain saved message when there are no invitations", async () => {
    await announceSave({
      savedMessage: "Raid created successfully",
      handle: "10.82841/abc",
      invitations: [],
      openSnackbar,
    });

    expect(registerInvitation).not.toHaveBeenCalled();
    expect(openSnackbar).toHaveBeenCalledWith(
      "Raid created successfully",
      3000,
      "success"
    );
  });

  it("adds the invitation result to the saved message", async () => {
    registerInvitation.mockResolvedValue(ok());

    await announceSave({
      savedMessage: "Raid updated successfully",
      handle: "10.82841/abc",
      invitations: [{ contributorId: A, email: "a@example.edu" }],
      openSnackbar,
    });

    expect(openSnackbar).toHaveBeenCalledWith(
      "Raid updated successfully. Invitation queued for 1 contributor. The status next to each iD shows whether the email was sent.",
      6000,
      "success"
    );
  });

  it("shows an error, still saying the RAiD was saved, when an invitation fails", async () => {
    registerInvitation.mockResolvedValue({ ok: false, reason: "forbidden" });

    await announceSave({
      savedMessage: "Raid created successfully",
      handle: "10.82841/abc",
      invitations: [{ contributorId: A, email: "a@example.edu" }],
      openSnackbar,
    });

    const [message, duration, severity] = openSnackbar.mock.calls[0];
    expect(message).toMatch(/^Raid created successfully\. 1 invitation could not be sent/);
    expect(duration).toBe(12000);
    expect(severity).toBe("error");
  });

  it("sends nothing when the saved RAiD has no readable handle", async () => {
    await announceSave({
      savedMessage: "Raid created successfully",
      handle: undefined,
      invitations: [{ contributorId: A, email: "a@example.edu" }],
      openSnackbar,
    });

    expect(registerInvitation).not.toHaveBeenCalled();
    expect(openSnackbar).toHaveBeenCalledWith("Raid created successfully", 3000, "success");
  });
});
