# RAiD Agency Static App Developer Documentation

This document provides technical documentation for developers working on the RAiD Agency Static App.

## Architecture Overview

The RAiD Agency Static App is built on the Astro framework, using a static site generation approach to create a lightweight, fast-loading application for browsing RAiD (Research Activity Identifier) data.

```
┌─────────────────┐     ┌─────────────────┐     ┌─────────────────┐
│                 │     │                 │     │                 │
│  Data Fetching  │────▶│  Static Site    │────▶│  Static HTML    │
│  (Node Modules) │     │  Generation     │     │  (User Browser) │
│                 │     │  (Astro)        │     │                 │
└─────────────────┘     └─────────────────┘     └─────────────────┘
```

### Key Components

1. **Data Fetching**: Node modules fetch data from the RAiD API
2. **Static Site Generation**: Astro transforms the data into static HTML
3. **Component Rendering**: Specialized components for each RAiD data type

## Detailed Technical Documentation

### Data Acquisition

The application fetches data using Node.js scripts in the `scripts/` directory:

- `fetch-raids.js`: Main orchestrator that authenticates, fetches all public RAiD data, and coordinates all enrichment steps
- `fetch-embargoed-raids.js`: Fetches embargoed RAiD summaries using a separate dumper client
- `fetch-citation.js`: Fetches APA citations from DOI.org with optional caching
- `fetch-orcidData.js`: Enriches contributor data with ORCID display names
- `fetch-ror.js`: Enriches organisation data with names from the ROR API
- `fetch-sp.js`: Fetches service point names from the RAiD API
- `fetch-handles.js`: Extracts unique handles from RAiD data
- `tokenManager.js`: Manages the OAuth token lifecycle. It re-fetches tokens before expiry, so long-running scripts never send an expired token

The data flow is as follows:

1. Load configuration from `public/app-config.json` and secrets from environment variables
2. Authenticate with IAM using OAuth 2.0 client credentials to obtain a bearer token
3. Fetch all public RAiD data from the API
4. Enrich each RAiD record with DOI citations, ORCID contributor names, ROR organisation names, and service point names
5. Fetch embargoed RAiD summaries using the dumper client credentials
6. Save all enriched data to `src/raw-data/` as JSON
7. JSON data parsed by Astro during the build process

### Data Processing

The Astro framework processes the data during build:

1. Data is loaded and parsed from JSON files
2. Routes are generated for each RAiD using `getStaticPaths()`
3. Data is passed to components for rendering
4. Static HTML is generated

### Components

Components are organized by functionality:

- **Structural Components**: Layout, navigation, headers
- **RAiD Components**: Specialized for different RAiD data types
- **Utility Components**: Reusable interface elements

Each raid-component follows this general pattern:

```typescript
// Example component pattern
export interface Props {
  raid: RaidDto;
}

const { raid } = Astro.props;
const data = extractRelevantData(raid);

function extractRelevantData(raid: RaidDto) {
  // Process and extract the specific data needed by this component
  return processedData;
}
```

### Data Models

The application uses TypeScript interfaces generated from OpenAPI specifications to ensure type safety:

- Interfaces define the structure of RAiD data
- Components are strongly typed using these interfaces
- Data transformations maintain type safety

### Routing

The application uses Astro's file-based routing system:

- Pages in `src/pages/` map to routes in the application
- Dynamic routes use the `[param]` naming convention
- Nested routes (like `/raids/[prefix]/[suffix]`) match RAiD identifier patterns

### API Integration

The application integrates with the RAiD API:

1. Authentication via OAuth 2.0 client credentials flow (machine-to-machine, with no user session)
2. Tokens are managed by `TokenManager`, which automatically re-fetches a new token when the current one is within 60 seconds of expiry. This ensures long-running build scripts (30+ minutes) never fail due to an expired token
3. Bearer token used for authenticated API requests (`/raid/all-public`, `/service-point/`, `/raid/all-embargoed`)
4. Responses processed and transformed into site content

## Data Mapping System

The application uses a mapping system to translate codes and identifiers into human-readable values:

- `general-mapping.json`: General mappings for various codes
- `language.json`: Maps language codes to language names
- `subject-mapping.json`: Maps subject codes to subject names

To add a new mapping:

1. Add the mapping file to `src/mapping/data/`
2. Update the appropriate utility file to use the mapping
3. Use the mapping in components as needed

## Caching and Performance

The application uses several techniques to optimize performance:

1. Static site generation for fast loading
2. Data fetched at build time, not runtime
3. Minimal JavaScript in the client
4. Tailwind CSS for optimized styling

## Troubleshooting

### Common Issues

1. **Missing settings or authentication failures**: The build names every required setting that is missing. Check that `apiEndpoint`, `iamEndpoint`, `iamClientId`, `raidEnv`, `appUrl` and `supportEmail` are set in `public/app-config.json` and that `IAM_CLIENT_SECRET` is set as an environment variable
2. **`unauthorized_client` or `HTTP 401` from Keycloak**: The build asks for a token as `static-page-client` (and as the dumper client for embargoed RAiDs). The error names the server and the client it used, for example `Token request to https://iam.test.raid.org.au/... as client 'static-page-client' failed`. Check that the server is the right one for the environment and that the secret belongs to that server's client. The start of the build log lists `iamEndpoint`, `iamClientId`, `raidDumperClientId`, `raidEnv` and `apiEndpoint` with the source of each value
3. **A warning that an environment variable is ignored**: `public/app-config.json` takes precedence over environment variables such as `IAM_ENDPOINT`. If both are set and differ, the build warns, and the file's value is the one used. Make the file hold the right value, or remove it from the file so the variable applies
4. **`HTTP 403` when fetching RAiDs**: The token was accepted, but the client lacks permission. `/raid/all-public` needs the `raid-dumper` role on the `static-page-client` service account in that environment's Keycloak
5. **Build Errors**: Check the data format and TypeScript errors
6. **Component Errors**: Verify component props and data structure

### Debugging Tips

- Check the script output for API errors (token acquisition, enrichment failures, cache stats)
- Inspect the JSON data files in `src/raw-data/` to verify correct format
- Use TypeScript to catch type errors during development
- Review Astro build logs for component rendering issues

## Extending the Application

### Adding a New RAiD Data Type

To add a new RAiD data type component:

1. Create a new component in `src/components/raid-components/`
2. Update TypeScript interfaces if needed
3. Add the component to the RAiD detail page template
4. Test with various data scenarios

### Adding a New Page

To add a new page:

1. Create a new `.astro` file in `src/pages/`
2. Import required components and data services
3. Implement the page layout and functionality
4. Update navigation components if needed

## API Reference

### Configuration

Non-secret configuration lives in `public/app-config.json`. The build reads the whole file, and nginx also serves it as `/app-config.json`. Only Google Analytics reads it again in the browser, at runtime. Everything else, including all the header and footer branding, is read at build time and baked into the static HTML, so changing the file on a running site has no effect on it and needs a rebuild. See [Landing page branding](#landing-page-branding-header-and-footer).

| Field | Description |
|---|---|
| `apiEndpoint` | **Required.** RAiD API base URL |
| `iamEndpoint` | **Required.** Keycloak IAM base URL |
| `iamClientId` | **Required.** OAuth client ID for public data fetching |
| `raidDumperClientId` | OAuth client ID for embargoed data. Required only to fetch embargoed RAiDs |
| `raidEnv` | **Required.** Environment name: `prod` \| `demo` \| `test` \| `dev` |
| `appUrl` | **Required.** Base URL of the agency's RAiD web app, used for the Show, Edit and new RAiD links (for example `https://app.prod.raid.org.au` for ARDC prod). File only, not an environment variable; the build stops if it is missing. Baked into the static HTML, so changing it needs a rebuild |
| `supportEmail` | **Required.** The helpdesk address, shown in the footer as `Support: <address>`. A top-level setting, like in the web app. File only, not an environment variable; the build stops if it is missing or blank. Read at build time |
| `contactEmail` | Optional. A second, general contact address, shown in the footer after the helpdesk address as `Contact: <address>`. Read at build time |
| `siteUrl` | **Required.** Public URL the site is served from, for example `https://static.your-env.raid.org.au`. Used for the sitemap and for the related RAiD links, which point to `<siteUrl>/raids/<handle>`. There is no default. File only, not an environment variable; the build stops if it is missing or blank. Baked into the static HTML, so changing it needs a rebuild |
| `raidResolverUrl` | Global RAiD resolver shown above the title and copied to the clipboard. Should be `https://raid.org/` for every agency (a trailing slash is optional), which is the default, so it can normally be omitted; `raid.org` redirects each handle to the agency's landing page. Replaces the old `raidUrl` key, which is ignored. Baked into the static HTML, so changing it needs a rebuild |
| `analytics.gaMeasurementId` | Google Analytics ID for prod. Read at runtime in the browser, so it can change without a rebuild. Optional |
| `analytics.gaMeasurementIdDemo` | Google Analytics ID for demo. Read at runtime. Optional |
| `caching.enabled` | Optional. Enable citation caching. Default `false` |
| `caching.ttlMs` | Optional. Cache TTL in milliseconds. Default 5 days |
| `header.topBar.*`, `footer.*` | Header bar and footer, read at build time. See the next section |

### Landing page branding (header and footer)

**The footer** has two variants, chosen with `footer.variant`:

- **`generic`** (the default) is a simple, neutral footer in a full-width strip below the page: white in light mode and black in dark mode. It is one centred line: the configured `footer.links`, then `Support: <supportEmail>`, then `Contact: <contactEmail>` if set, with a thin line between items. It names no agency and loads no script.
- **`ardc`** is ARDC's own footer component, with its fixed RAiD quick links, its legal links and its ACN number. It loads a script hosted by ARDC. A provider other than ARDC should not use it.

**The header bar** above the navbar is ARDC's mega-menu, also loaded from ARDC. It is off by default, and a provider other than ARDC should leave it off. The site has no neutral configurable header yet (RAID-1036).

**All of these are read at build time.** They are baked into the static HTML, so editing `app-config.json` in a running container, on S3 or through `APP_CONFIG_URL` changes nothing visible. Rebuild the site after any change here.

| Setting | Default | What it does |
|---|---|---|
| `footer.show` | `true` | `false` hides the footer completely |
| `footer.variant` | `generic` | `generic` or `ardc`. An unknown value falls back to `generic`, with a warning in the build log |
| `footer.links` | empty | Links shown in the generic footer, each `{ "label", "path" }`. A label is required and the address must be `https` or `mailto`: any other link is dropped. In the ARDC footer only the web links are shown, because that footer has its own help links |
| `header.topBar.show` | `false` | `true` shows the ARDC mega-menu above the navbar and loads its script from ardc.edu.au |
| `header.topBar.height` | empty | The height of the RAiD logo in the navbar, for example `"55px"` |

**To run the site without any ARDC header or footer**, leave `header.topBar.show` as `false` and leave `footer.variant` out (or set it to `generic`). The footer then shows only your links and your support and contact addresses. To hide the footer completely, set `footer.show` to `false`. `app-config.template.json` and the committed `public/app-config.json` (a local development file) are set up this way. ARDC's settings, with `header.topBar.show` set to `true` and `footer.variant` set to `ardc`, are in [app-config.ardc.example.json](../../../raid-agency-app-static/app-config.ardc.example.json). It is the ARDC demo environment, so change the addresses for other ARDC environments.

**Moving an existing site.** A site that had `footer.show` set to `true` used to get the ARDC footer. It now gets the generic one, so an ARDC environment must add `"variant": "ardc"` to its `footer` section. Every site must also add `supportEmail`, or the build stops.

**Settings that are in the template but are not read.** Editing these changes nothing. They are kept in the template and the types for now, and RAID-1036 will replace them:

- `header.topBar.label` and `header.topBar.href`
- `footer.main.logos` and `footer.main.text`
- `footer.copyright`
- `footer.showSocialLinks` and `footer.socialLinks`

In the ARDC footer, the quick links ("About RAiD", "Request Support", "Contact the ARDC" and so on) are fixed in the site's source, not in config, and do not read `supportEmail` or `contactEmail`. "Request Support" goes to `services@ardc.edu.au` and "Contact the ARDC" to `contact@ardc.edu.au`.

For a quick table of the required and optional settings, see the [configuration reference](../configuration/README.md#landing-pages-raid-agency-app-static).

### Secrets (environment variables only)

Secrets are **never** stored in `app-config.json`.

| Variable | Description |
|---|---|
| `IAM_CLIENT_SECRET` | OAuth client secret for public data fetching |
| `RAID_DUMPER_CLIENT_SECRET` | OAuth client secret for embargoed data |

### Optional performance tuning (environment variables)

| Variable | Default | Description |
|---|---|---|
| `DATA_DIR` | `./src/raw-data` | Where the fetched data is written |
| `CONCURRENT_DOI_REQUESTS` | `5` | Parallel DOI requests |
| `DOI_REQUEST_DELAY` | `100` | Delay between DOI batches (ms) |
| `CONCURRENT_ROR_REQUESTS` | `5` | Parallel ROR requests |
| `ROR_REQUEST_DELAY` | `100` | Delay between ROR batches (ms) |
| `REQUEST_TIMEOUT` | `30000` | HTTP request timeout (ms) |
| `MAX_RETRIES` | `3` | Maximum retry attempts |
| `ENABLE_CACHING` | `false` | Enable citation caching. Used only when `caching.enabled` is not in the file |
| `CACHING_TIME` | `432000000` | Cache TTL (ms). Used only when `caching.ttlMs` is not in the file |
| `VERBOSE_LOGGING` | `false` | Enable detailed logging |


### API Endpoints

The application provides several API endpoints:

- `/api/raids.json`: Returns all RAiD data
- `/api/handles.json`: Returns RAiD handles
- `/api/all-handles.json`: Returns handles from all environments
- `/api/raid-files-list.json`: Returns a list of available RAiD files
