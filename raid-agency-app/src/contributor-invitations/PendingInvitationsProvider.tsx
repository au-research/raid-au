import type { ReactNode } from "react";
import {
  PendingInvitationsContext,
  type PendingInvitations,
} from "./pending-invitations";

export function PendingInvitationsProvider({
  value,
  children,
}: {
  value: PendingInvitations;
  children: ReactNode;
}) {
  return (
    <PendingInvitationsContext.Provider value={value}>
      {children}
    </PendingInvitationsContext.Provider>
  );
}
