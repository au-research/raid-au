// hooks/useGoogleAnalytics.tsx
import { useEffect } from 'react';
import { useRuntimeConfig } from '@/config';

declare global {
  interface Window {
    gtag?: (...args: unknown[]) => void;
  }
}

/**
 * Pages whose address carries a secret: an invitation token (`/invitations/...`)
 * or ORCID's one-time `code` and `state` (`/orcid/callback`). Google Analytics
 * reports the page address, so it must not run on these pages (RAID-977).
 */
export const isResearcherPath = (pathname: string): boolean =>
  pathname.startsWith("/invitations/") ||
  pathname === "/orcid/callback" ||
  pathname.startsWith("/orcid/callback/");

export const useGoogleAnalytics = () => {
  const { googleAnalytics } = useRuntimeConfig();

  useEffect(() => {
    // A researcher arrives from an email or from ORCID with a full page load,
    // so not starting analytics here keeps the address out of it.
    if (isResearcherPath(window.location.pathname)) return;

    const hostname = window.location.hostname;
    const isProduction = import.meta.env.PROD || hostname.includes('prod');
    const isDemo = hostname.includes('demo');

    let gaId: string | null = null;

    if (isProduction) {
      gaId = googleAnalytics.measurementId ?? null;
    } else if (isDemo) {
      gaId = googleAnalytics.measurementIdDemo ?? null;
    } else {
      gaId = null;
    }

    // Only proceed if we have GA ID and in prod/demo
    if (!((isProduction || isDemo) && gaId)) return;
    // Check if GA already loaded
    if (document.querySelector(`script[src*="gtag/js?id=${gaId}"]`)) {
      return;
    }
    // Create the gtag script tag
    const gtagScript = document.createElement('script');
    gtagScript.async = true;
    gtagScript.src = `https://www.googletagmanager.com/gtag/js?id=${gaId}`;
    document.head.appendChild(gtagScript);

    // Create the inline script
    const inlineScript = document.createElement('script');
    inlineScript.textContent = `
      window.dataLayer = window.dataLayer || [];
      function gtag(){window.dataLayer.push(arguments);}
      window.gtag = gtag;
      gtag('js', new Date());
      gtag('config', '${gaId}');
    `;
    document.head.appendChild(inlineScript);
  }, []); // Run once only

  const trackEvent = (eventName: string, parameters?: Record<string, unknown>) => {
    if (window.gtag) {
      window.gtag('event', eventName, parameters || {});
    } else {
      console.warn('GA: gtag not available for event:', eventName);
    }
  };

  return { trackEvent };
};
// Usage: Call useGoogleAnalytics() in your main App component to initialize GA
