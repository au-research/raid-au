# Configuration reference: required and optional settings

This page lists every setting in `app-config.json` for the two front-end applications, with the required settings first and the optional settings after them. It is a quick reference. The deployment guides explain how to set each one up.

- [Web app deployment guide](../raid-agency-app/DEPLOYMENT.md)
- [Landing pages guide](../raid-agency-app-static/DOCUMENTATION.md)
- Starting files: [web app template](../../../raid-agency-app/app-config-examples/app-config.template.json), [web app ARDC example](../../../raid-agency-app/app-config-examples/app-config.ardc.example.json), [landing pages template](../../../raid-agency-app-static/app-config.template.json) and [landing pages ARDC example](../../../raid-agency-app-static/app-config.ardc.example.json)

Each application has its own `app-config.json`. They are separate files with different settings.

| | Web app (`raid-agency-app`) | Landing pages (`raid-agency-app-static`) |
|---|---|---|
| When settings are read | When the page loads in the browser. A change needs no rebuild. | When the site is built. A change needs a rebuild. The Google Analytics IDs are the one exception: they are read in the browser. |
| Where the file lives | Outside the build (S3, a volume mount or `APP_CONFIG_URL`). The `public/app-config.json` in the repository is for local development only. | `public/app-config.json` at build time. |
| If a required setting is missing | The app shows an error and does not start. | The build stops with a message naming the setting. |

---

## Web app (`raid-agency-app`)

### Required to start the app

If any of these is missing, blank or invalid, the app shows a red error and does not load. The error names the setting, never its value.

| Setting | Type | What it does |
|---|---|---|
| `keycloak.url` | URL | Address of the Keycloak server. Used for sign-in and to look up the realm's login theme. |
| `keycloak.realm` | text | Name of the Keycloak realm. |
| `keycloak.clientId` | text | The web app's client ID in that realm. |
| `apiBaseUrl` | URL | Address of the RAiD API. |
| `environment` | text | Name of the environment, for example `prod`, `demo`, `test` or `dev`. Every environment except `prod` shows the "not a production system" banner. |
| `supportEmail` | email address | The helpdesk address, shown to people who need help. It appears in the footer, error messages and the banner shown when branding cannot be loaded. |

### Required for full functionality

If any of these is missing or invalid, the app still starts. It shows an amber warning banner naming the setting, and the feature that needs it may not work.

| Setting | Type | What it does |
|---|---|---|
| `services.staticProd` | URL | Address of the production landing pages. The app reads `/api/all-handles.json` from it to find which environment a RAiD belongs to. |
| `services.staticBase` | URL | Address of the landing pages for each environment. `{env}` is replaced with the environment name. The app reads `/raids/<handle>.json` from it. |
| `app.orcid.placeholder` | text | Placeholder text in the ORCID and ISNI field. |
| `app.orcid.helpText` | text | Help text under the ORCID and ISNI field. |

### Optional

Leave out any of these and nothing breaks. A wrong value is ignored and named in an amber banner.

| Setting | Type or allowed values | If omitted | What it does |
|---|---|---|---|
| `services.invite` | URL | Invitations are switched off. | Address of the invite service. |
| `googleAnalytics.measurementId` | Google tag ID, for example `G-ABC123XYZ` | No tracking on production hosts. | Used on hosts whose name contains `prod`. |
| `googleAnalytics.measurementIdDemo` | Google tag ID | No tracking on demo hosts. | Used on hosts whose name contains `demo`. |
| `contactEmail` | email address | Not shown. | A second contact address, shown in the neutral footer after `supportEmail`. |
| `organisation.name` | text | The About, Privacy and Terms pages do not name an organisation. | The organisation that runs the service. |
| `organisation.url` | `https` URL | The organisation's name is not a link. | The organisation's website. It is used only together with `organisation.name`: it links the name on the About and Privacy pages. |
| `organisation.privacyPolicyUrl` | `https` URL | The Privacy page makes no policy claim. | The organisation's privacy policy. |
| `organisation.termsUrl` | `https` URL | The Terms page points people to the helpdesk. | The organisation's terms and conditions. |
| `organisation.dataDeletionDays` | positive whole number | The Privacy page gives no deletion period. | Days within which the organisation deletes data on request. |
| `theme` | MUI palette, typography, shape and mode | The neutral RAiD colours and fonts. | Colours and fonts. Every field inside it is optional. See [Theme fields](../raid-agency-app/DEPLOYMENT.md#theme-fields). |
| `header.title` | text | No title beside the logo. | Text shown beside the logo. |
| `header.logo.light` | image path | `/raid-logo-light.svg` | Logo in light mode. |
| `header.logo.dark` | image path | `/raid-logo-dark.svg` | Logo in dark mode. |
| `header.logo.alt` | text | `RAiD` | The logo's alternative text. |
| `header.logo.height` | number (pixels) | `40` | Logo height. |
| `header.menu` | `none` or `ardc` | `none` | `ardc` shows the ARDC mega menu and loads its script. |
| `header.navLinks` | list of `{ "label", "path" }` | No links after Home and Your RAiDs. | Header links. |
| `footer.variant` | `generic` or `ardc` | `generic` | `ardc` shows the ARDC footer and loads its script. |
| `footer.links` | list of `{ "label", "path" }` | No links. | Footer links. |

**How branding settings are used.** `theme`, `header` and `footer` apply only when the realm's login theme is not `raid-custom`. With `raid-custom` (or no theme, or a failed lookup), the app shows its neutral look and ignores these sections. With another theme, a setting you leave out keeps its neutral value. If the theme is not `raid-custom` and none of the three sections is set, the app shows the neutral look and a banner naming the theme. `organisation`, `contactEmail` and `googleAnalytics` are read whatever the theme.

**Links.** Every link needs a `label`. Its `path` must be an `https` or `mailto` address, or the link is dropped.

### No longer read

| Setting | What to do |
|---|---|
| `branding` and everything inside it, including `branding.default` and `branding.content` | Move `theme`, `header` and `footer` to the top level of the file and delete `branding`. The app shows a banner naming it until you do. |
| A footer link with `"contact": true` | Remove it and use `supportEmail` instead. |
| `services.orcid` | Delete it when convenient. The app no longer calls the central ORCID integration and ignores this setting. |

Any other key in the file is ignored.

---

## Landing pages (`raid-agency-app-static`)

### Required to build the site

If any of these is missing, the build stops and names it. Where a setting can also come from an environment variable, the variable is shown. The file value wins.

| Setting | Type | Environment variable | What it does |
|---|---|---|---|
| `apiEndpoint` | URL | `API_ENDPOINT` | Address of the RAiD API. |
| `iamEndpoint` | URL | `IAM_ENDPOINT` | Address of the Keycloak server. |
| `iamClientId` | text | `IAM_CLIENT_ID` | Keycloak client used to fetch public RAiD data. |
| `raidEnv` | text | `RAID_ENV` | Name of the environment: `prod`, `demo`, `test` or `dev`. |
| `appUrl` | URL | None. File only. | Address of the agency's web app, used for the Show in RAiD App, Edit in RAiD App and new RAiD links. |
| `siteUrl` | URL | None. File only. | The public address the site is served from, for example `https://static.your-env.raid.org.au`. Used for the sitemap and the related RAiD links. There is no default. A blank value counts as missing. |
| `supportEmail` | email address | None. File only. | The helpdesk address, shown in the footer. A blank value counts as missing. |
| (secret) | text | `IAM_CLIENT_SECRET`. Environment only. | Secret for the `iamClientId` client. Never put it in the file. |

### Required only to fetch embargoed RAiDs

| Setting | Type | Environment variable | What it does |
|---|---|---|---|
| `raidDumperClientId` | text | `RAID_DUMPER_CLIENT_ID` | Keycloak client used to fetch embargoed RAiDs. |
| (secret) | text | `RAID_DUMPER_CLIENT_SECRET`. Environment only. | Secret for that client. Never put it in the file. |

### Optional

| Setting | Type or allowed values | If omitted | What it does |
|---|---|---|---|
| `contactEmail` | email address | Not shown. | A second contact address, shown in the generic footer after `supportEmail`. |
| `raidResolverUrl` | URL | `https://raid.org/` | Address of the global RAiD resolver, shown above each title. |
| `analytics.gaMeasurementId` | Google tag ID | No tracking on production hosts. | Read in the browser. Used on hosts whose name contains `prod`. |
| `analytics.gaMeasurementIdDemo` | Google tag ID | No tracking on demo hosts. | Read in the browser. Used on hosts whose name contains `demo`. |
| `caching.enabled` | `true` or `false` | `false` | Keeps citation lookups between builds. |
| `caching.ttlMs` | number (milliseconds) | 5 days | How long a cached citation stays valid. |
| `header.topBar.show` | `true` or `false` | `false` | `true` shows the ARDC mega menu above the navbar and loads its script from ardc.edu.au. |
| `header.topBar.height` | text, for example `"55px"` | Empty | Height of the RAiD logo in the navbar. |
| `footer.show` | `true` or `false` | `true` | `false` hides the footer completely. |
| `footer.variant` | `generic` or `ardc` | `generic` | `generic` is a simple line with the links, the support address and the contact address, and loads no script. `ardc` shows the ARDC footer and loads its script. |
| `footer.links` | list of `{ "label", "path" }` | No links. | Links shown in the generic footer. The `ardc` footer shows only the web links (`https`). |

A link needs a `label` and an `https` or `mailto` address, or it is dropped.

### No longer read

Editing these changes nothing. They stay in the template for now and RAID-1036 will replace them.

| Setting |
|---|
| `header.topBar.label` and `header.topBar.href` |
| `footer.main.logos` and `footer.main.text` |
| `footer.copyright` |
| `footer.showSocialLinks` and `footer.socialLinks` |

The older key `raidUrl` is also ignored. Use `raidResolverUrl`.

### Settings that are environment variables only

These tune the data fetch and are not part of `app-config.json`.

| Variable | Default | What it does |
|---|---|---|
| `DATA_DIR` | `./src/raw-data` | Where the fetched data is written. |
| `CONCURRENT_DOI_REQUESTS` | `5` | Parallel citation requests. |
| `DOI_REQUEST_DELAY` | `100` | Delay between citation batches, in milliseconds. |
| `CONCURRENT_ROR_REQUESTS` | `5` | Parallel ROR requests. |
| `ROR_REQUEST_DELAY` | `100` | Delay between ROR batches, in milliseconds. |
| `REQUEST_TIMEOUT` | `30000` | HTTP timeout, in milliseconds. |
| `MAX_RETRIES` | `3` | Retries for a failed request. |
| `ENABLE_CACHING` | `false` | Citation caching. Used only when `caching.enabled` is not in the file. |
| `CACHING_TIME` | `432000000` | Cache validity in milliseconds. Used only when `caching.ttlMs` is not in the file. |
| `VERBOSE_LOGGING` | `false` | Detailed logging. |
