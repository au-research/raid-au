const LOCAL_WEB_APP_URL = "http://localhost:7080";

export interface AppUrlInput {
  appUrl?: string;
  raidEnv?: string;
}

/**
 * Resolves the base URL of the RAiD web app used by the Show, Edit and New
 * links. `appUrl` is required by the data fetch script, so the localhost
 * default only applies where that check is bypassed, such as unit tests and CI
 * stubs. There is no per-environment guess, so no agency's address is built in.
 */
export function resolveAppUrl({ appUrl }: AppUrlInput): string {
  const configured = appUrl?.trim();
  if (configured) {
    return configured.replace(/\/+$/, "");
  }

  return LOCAL_WEB_APP_URL;
}
