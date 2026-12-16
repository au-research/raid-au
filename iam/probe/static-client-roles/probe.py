#!/usr/bin/env python3
"""Read-only probe: what can the static site build clients do in one environment?

For static-page-client and raid-access-handler it mints a client_credentials token with
the credentials the Deploy-Static CodeBuild buildspec really uses, prints the token's
realm roles, and calls the endpoints that matter. It also prints the embargo Lambda's
client (access-handler) roles for comparison.

Usage:
    python3 -I probe.py <aws-profile> <env>     e.g. probe.py raido-prod prod

Needs AWS credentials for the profile (CodeBuild, Lambda read). Makes only GET requests
to the API, and never prints a secret.
"""
import base64
import json
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

TIMEOUT = 60
SERVICE_POINT_ID = "20000001"
CALLS = {
    "static-page-client": ["/raid/all-public", "/service-point/", "/service-point/public",
                           f"/service-point/{SERVICE_POINT_ID}"],
    "raid-access-handler": ["/raid/all-embargoed", f"/service-point/{SERVICE_POINT_ID}"],
}
ALWAYS_PRESENT = {"default-roles-raid", "offline_access", "uma_authorization"}

profile, env = sys.argv[1], sys.argv[2]
iam, api = f"https://iam.{env}.raid.org.au", f"https://api.{env}.raid.org.au"


def aws(*args):
    return json.loads(subprocess.run(
        ["aws", *args, "--profile", profile, "--region", "ap-southeast-2", "--output", "json"],
        check=True, capture_output=True, text=True).stdout)


def token(client_id, client_secret):
    body = urllib.parse.urlencode({"grant_type": "client_credentials", "client_id": client_id,
                                   "client_secret": client_secret}).encode()
    return json.load(urllib.request.urlopen(
        f"{iam}/realms/raid/protocol/openid-connect/token", body, timeout=TIMEOUT))["access_token"]


def roles(tok):
    part = tok.split(".")[1]
    claims = json.loads(base64.urlsafe_b64decode(part + "=" * (-len(part) % 4)))
    return sorted(set((claims.get("realm_access") or {}).get("roles", [])) - ALWAYS_PRESENT)


def status(path, tok):
    req = urllib.request.Request(api + path, headers={"Authorization": f"Bearer {tok}"})
    try:
        return urllib.request.urlopen(req, timeout=TIMEOUT).status
    except urllib.error.HTTPError as e:
        return e.code


spec = aws("codebuild", "batch-get-projects", "--names", "Deploy-Static")["projects"][0]["source"]["buildspec"]
buildspec = dict(re.findall(r'"([A-Z_]+)"\s*:\s*"([^"]*)"', spec))
creds = {
    buildspec["IAM_CLIENT_ID"]: buildspec["IAM_CLIENT_SECRET"],
    buildspec["RAID_DUMPER_CLIENT_ID"]: buildspec["RAID_DUMPER_CLIENT_SECRET"],
}

for client_id, paths in CALLS.items():
    if client_id not in creds:
        print(f"{client_id}: not in the Deploy-Static buildspec")
        continue
    try:
        tok = token(client_id, creds[client_id])
    except urllib.error.HTTPError as e:
        print(f"{client_id}: token request failed with {e.code}")
        continue
    print(f"{client_id}: roles {roles(tok)}")
    for path in paths:
        print(f"  GET {path} -> {status(path, tok)}")

for fn in aws("lambda", "list-functions")["Functions"]:
    if "AccessHandler" not in fn["FunctionName"]:
        continue
    variables = aws("lambda", "get-function-configuration",
                    "--function-name", fn["FunctionName"])["Environment"]["Variables"]
    try:
        tok = token(variables["CLIENT_ID"], variables["CLIENT_SECRET"])
        print(f"embargo Lambda client {variables['CLIENT_ID']}: roles {roles(tok)}")
    except urllib.error.HTTPError as e:
        print(f"embargo Lambda client {variables['CLIENT_ID']}: token request failed with {e.code}")
