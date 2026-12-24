import { describe, expect, it } from "vitest";
import {
  createPendingInvitations,
  isValidInvitationEmail,
} from "./pending-invitations";

const A = "https://orcid.org/0000-0002-1825-0097";
const B = "https://orcid.org/0000-0001-5109-3700";

describe("isValidInvitationEmail", () => {
  it.each(["researcher@example.edu", "  a.b+c@uni.edu.au  "])(
    "accepts %s",
    (email) => expect(isValidInvitationEmail(email)).toBe(true)
  );

  it.each(["", "not-an-email", "a@b", "a b@example.edu", `${"a".repeat(250)}@x.io`])(
    "rejects %s",
    (email) => expect(isValidInvitationEmail(email)).toBe(false)
  );
});

describe("createPendingInvitations", () => {
  it("stores the trimmed email and returns it", () => {
    const store = createPendingInvitations();
    store.set(A, "  researcher@example.edu ");

    expect(store.get(A)).toBe("researcher@example.edu");
    expect(store.get(B)).toBe("");
  });

  it("removes an entry when the email is cleared", () => {
    const store = createPendingInvitations();
    store.set(A, "researcher@example.edu");
    store.set(A, "   ");

    expect(store.get(A)).toBe("");
    expect(store.forContributors([A])).toEqual([]);
  });

  it("returns only valid entries for contributors still on the RAiD", () => {
    const store = createPendingInvitations();
    store.set(A, "a@example.edu");
    store.set(B, "b@example.edu");

    expect(store.forContributors([A])).toEqual([
      { contributorId: A, email: "a@example.edu" },
    ]);
  });

  it("reports an invalid email and leaves it out of the entries", () => {
    const store = createPendingInvitations();
    store.set(A, "not-an-email");

    expect(store.hasInvalid()).toBe(true);
    expect(store.forContributors([A])).toEqual([]);

    store.set(A, "a@example.edu");
    expect(store.hasInvalid()).toBe(false);
  });

  it("forgets everything on clear", () => {
    const store = createPendingInvitations();
    store.set(A, "a@example.edu");
    store.clear();

    expect(store.get(A)).toBe("");
    expect(store.forContributors([A])).toEqual([]);
  });
});
