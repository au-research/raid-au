# Static site build client roles probe

A read-only check of what the static site build's Keycloak clients can do in one ARDC environment:

- `static-page-client` reads public RAiDs and service point names.
- `raid-access-handler` reads embargoed RAiDs.

For each client the probe:

1. Mints a `client_credentials` token with the credentials in that account's `Deploy-Static` CodeBuild buildspec.
2. Prints the token's realm roles, leaving out the three every account holds.
3. Calls the endpoints the build uses, including `GET /service-point/` (the service point list), plus `GET /service-point/20000001`, and prints the status codes.

It also prints the realm roles of the embargo Lambda's client (`access-handler`) for comparison.

## Run

```bash
python3 -I probe.py raido-test test
python3 -I probe.py raido-prod prod
```

You need AWS SSO credentials for the profile. The probe makes only GET requests to the API and never prints a secret.

## Expected result after the roles are reduced

```text
static-page-client: roles ['raid-dumper']
  GET /raid/all-public -> 200
  GET /service-point/ -> 200
  GET /service-point/public -> 200
  GET /service-point/20000001 -> 200
raid-access-handler: roles ['raid-access-handler']
  GET /raid/all-embargoed -> 200
  GET /service-point/20000001 -> 403
```

This is the state with only the role reset in place. `static-page-client` gets 403 on `/service-point/` and `/service-point/20000001` only after a separate API change removes `raid-dumper` from `GET /service-point/**`. The static build must move to `GET /service-point/public` before that change, or it will break.

## Limits

- It reads effective realm roles from the token, so it does not show group membership or client roles. Reading those needs the Keycloak admin API.
- It assumes the `iam.<env>.raid.org.au` and `api.<env>.raid.org.au` host names.
