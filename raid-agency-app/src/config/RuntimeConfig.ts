// keycloak, apiBaseUrl and environment are guaranteed by loadConfig() (the
// app does not start without them). The optional fields may be missing from
// a stale app-config.json; the app shows a warning banner when they are
// (see ConfigValidation.ts).
export interface RuntimeConfig {
  keycloak: {
    url: string;
    realm: string;
    clientId: string;
  };
  apiBaseUrl: string;
  environment: string;
  supportEmail?: string;
  googleAnalytics: {
    measurementId?: string;
    measurementIdDemo?: string;
  };
  services: {
    invite?: string;
    staticProd?: string;
    staticBase?: string;
    // The RA's ORCID updater (RAID-977). Optional: without it the app hides
    // the contributor email field and sends no invitations.
    orcidUpdater?: string;
  };
  app: {
    orcid: {
      placeholder?: string;
      helpText?: string;
    };
  };
}
