import { useEffect } from "react";

/**
 * Asks the browser to send no Referer header from this page, while it is
 * mounted. The researcher pages have an invitation token or an OAuth state in
 * their address, and the updater contract requires `Referrer-Policy:
 * no-referrer` so that neither can reach another site.
 *
 * This is the in-page measure. A response header from the web server is the
 * stronger one and belongs in the deployment (CDK) configuration.
 */
export function useNoReferrer(): void {
  useEffect(() => {
    const meta = document.createElement("meta");
    meta.name = "referrer";
    meta.content = "no-referrer";
    document.head.appendChild(meta);
    return () => {
      meta.remove();
    };
  }, []);
}
