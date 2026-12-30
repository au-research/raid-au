/**
 * Default config used when public/app-config.json is absent.
 * The header bar is hidden and the footer is the simple generic one; no endpoints are set.
 */

import type { AppConfig } from "./AppConfig.types";

const defaultConfig: AppConfig = {
  header: {
    topBar: {
      show: false,
      label: "",
      href: "",
      height: "",
    },
  },
  footer: {
    show: true,
    variant: "generic",
    main: {
      logos: [],
      text: [],
    },
    links: [],
    copyright: "",
    showSocialLinks: false,
    socialLinks: [],
  },
};

export default defaultConfig;
