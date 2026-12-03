import Banner from "@/components/alert-notifications/banner/Banner";

/**
 * Shown under the header when the realm uses a custom login theme but
 * app-config.json has no branding for it (RAID-1065). The app shows the
 * neutral RAiD look instead. It is not part of the app-config.json issues
 * because the file is valid; it just does not say how to brand this theme.
 */
export const MissingBrandingBanner = ({ themeName }: { themeName: string }) => (
  <Banner
    variant="warning"
    role="status"
    align="start"
    dismissible={false}
    title={
      <>
        The branding for the theme <code className="notification-banner__field">{themeName}</code>{" "}
        is missing from app-config.json, so the default RAiD look is shown.
      </>
    }
    message={
      <>
        Site administrators: add a <code className="notification-banner__field">theme</code>,{" "}
        <code className="notification-banner__field">header</code> or{" "}
        <code className="notification-banner__field">footer</code> section to app-config.json, or
        set the realm&apos;s login theme to raid-custom.
      </>
    }
  />
);
