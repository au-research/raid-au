# RAID Agency App API Endpoints

This document provides an overview of all API endpoints used by the RAID Agency application, based on analysis of the services directory.

## Common Patterns

- Every base URL comes from `app-config.json`, which the app reads when the page loads. Nothing is worked out from the host name. See the [configuration reference](../configuration/README.md).
  - RAiD API: `apiBaseUrl`
  - Keycloak: `keycloak.url` and `keycloak.realm`
  - ORCID contributor service: `services.orcid`
  - Invite service: `services.invite`. It is optional, and invitations are switched off without it.
  - Landing pages: `services.staticProd` and `services.staticBase` (`{env}` in it is replaced with the environment name)
- Authentication using Bearer tokens for secured endpoints
- RESTful API structure with resource-based URLs

## RAID Service

### Base URL: `${apiBaseUrl}/raid`

| Endpoint | Method | Purpose | Parameters | Response |
|----------|--------|---------|------------|----------|
| `/` | GET | Fetch all RAIDs | Query: `includeFields` (comma-separated list)<br>Headers: Authorization | Array of `RaidDto` |
| `/${handle}` | GET | Fetch a single RAID by handle | Path: `handle`<br>Headers: Authorization | `RaidDto` |
| `/${handle}/history` | GET | Fetch revision history of a RAID | Path: `handle`<br>Headers: Authorization | Array of `RaidHistoryType` |
| `/${handle}/${version}` | GET | Fetch one version of a RAID | Path: `handle`, `version`<br>Headers: Authorization | `RaidDto` |
| `/` | POST | Create a new RAID | Body: `RaidDto`<br>Headers: Authorization | `RaidDto` |
| `/${handle}` | PUT | Update an existing RAID | Path: `handle`<br>Body: `RaidDto`<br>Headers: Authorization | `RaidDto` |

## Service Points

### Base URL: `${apiBaseUrl}/service-point`

| Endpoint | Method | Purpose | Parameters | Response |
|----------|--------|---------|------------|----------|
| `/` | GET | Fetch all service points | Headers: Authorization | Array of `ServicePoint` |
| `/${id}` | GET | Fetch a single service point | Path: `id`<br>Headers: Authorization | `ServicePoint` |
| `/` | POST | Create a new service point | Body: `ServicePointCreateRequest`<br>Headers: Authorization | `ServicePoint` |
| `/${id}` | PUT | Update a service point | Path: `id`<br>Body: `ServicePointUpdateRequest`<br>Headers: Authorization | `ServicePoint` |

## Keycloak Service

### Base URL: `${keycloak.url}/realms/${keycloak.realm}`

| Endpoint | Method | Purpose | Parameters | Response |
|----------|--------|---------|------------|----------|
| `/theme?client_id=${keycloak.clientId}` | GET | Look up the realm's login theme, which decides the app's branding | Query: `client_id`. No authorization. | `{ "loginTheme": "<name>" }` or `{ "loginTheme": null }` |
| `/protocol/openid-connect/token` | POST | Refresh authentication token | Body: form data with grant_type, client_id, refresh_token | `RequestTokenResponse` |
| `/group` | GET | Get service point members | Query: `groupId`<br>Headers: Authorization | Group members data |
| `/group/grant` | PUT | Grant user access to service point | Body: `userId`, `groupId`<br>Headers: Authorization | Service point data |
| `/group/revoke` | PUT | Revoke user access from service point | Body: `userId`, `groupId`<br>Headers: Authorization | Service point data |
| `/group/group-admin` | PUT | Add user to group admins | Body: `userId`, `groupId`<br>Headers: Authorization | Service point data |
| `/group/group-admin` | DELETE | Remove user from group admins | Body: `userId`, `groupId`<br>Headers: Authorization | Service point data |
| `/group/active-group` | PUT | Add active group attribute | Body: `activeGroupId` <br>Headers: Authorization | No content |
| `/group/active-group` | DELETE | Remove active group attribute | Body: `userId`<br>Headers: Authorization | No content |
| `/group/leave` | PUT | Remove user from service point | Body: `userId`, `groupId`<br>Headers: Authorization | No content |

## Invite Service

### Base URL: `${services.invite}`

| Endpoint | Method | Purpose | Parameters | Response |
|----------|--------|---------|------------|----------|
| `/invite` | POST | Send invite to user | Body: `inviteeEmail`, `inviteeOrcid`, `title`, `handle`<br>Headers: Authorization | Invitation data |
| `/invite/fetch` | GET | Fetch invites for user | Headers: Authorization | Array of invitations |
| `/invite/accept` | POST | Accept an invitation | Body: `code`, `handle`<br>Headers: Authorization | Acceptance response |
| `/invite/reject` | POST | Reject an invitation | Body: `code`, `handle`<br>Headers: Authorization | Rejection response |

## Contributor Service

### Base URL: `${services.orcid}`

| Endpoint | Method | Purpose | Parameters | Response |
|----------|--------|---------|------------|----------|
| `/contributors` | POST | Fetch ORCID contributors | Body: `handle`<br>Headers: Content-Type | Contributors data |

## ISNI Service

### Base URL: `${apiBaseUrl}/ui/isni`

This is a frontend helper endpoint on the RAiD API, not part of its public contract. It needs authorization like the other endpoints.

| Endpoint | Method | Purpose | Parameters | Response |
|----------|--------|---------|------------|----------|
| `/${isni}/name` | GET | Look up the name for an ISNI | Path: `isni`<br>Headers: Authorization | Name data |

## Related Object Service

### External DOI APIs

| Endpoint | Method | Purpose | Parameters | Response |
|----------|--------|---------|------------|----------|
| `https://doi.org/doiRA/${handle}` | GET | Get DOI registration agency | Path: `handle` | `DoiRaData` |
| `https://api.crossref.org/works/${handle}` | GET | Get Crossref metadata | Path: `handle` | `CrossrefData` |
| `https://api.datacite.org/dois/${handle}` | GET | Get Datacite metadata | Path: `handle` | `DataciteData` |
| `https://doi.org/api/handles/${handle}?type=url` | GET | Get DOI handle data | Path: `handle`<br>Query: `type=url` | `DoiUrlData` |

## Related RAID Service

| Endpoint | Method | Purpose | Parameters | Response |
|----------|--------|---------|------------|----------|
| `${services.staticProd}/api/all-handles.json` | GET | Get the environment each handle belongs to | None | Map of handles to environments |
| `${services.staticBase}/raids/${handle}.json` | GET | Get RAID metadata from the landing pages of the handle's environment (`{env}` is replaced with that environment) | Path: `handle`<br>Headers: Content-Type | RAID data |

## Where the addresses are built

- `src/constants/apiConstants.ts` builds every endpoint above from the runtime config, when it is first used.
- `getDefaultHeaders(token)` in `src/services/raid.ts` builds the headers, including Authorization, for the RAiD API requests.
- `transformBeforeUpdate()`: Transforms RAID data before updates (handling empty dates)