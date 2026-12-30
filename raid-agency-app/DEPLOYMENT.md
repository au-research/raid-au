# RAiD Agency App — Deployment Guide

The app is configured at runtime via a single `app-config.json` file fetched on every page load. This means environment-specific values (API URLs, Keycloak config, branding) can be updated **without rebuilding or redeploying** the application.

---

## app-config.json Structure

```json
{
  "keycloak": {
    "url": "https://iam.{env}.raid.org.au",
    "realm": "raid",
    "clientId": "your-client-id"
  },
  "apiBaseUrl": "https://api.{env}.raid.org.au",
  "environment": "{env}",
  "supportEmail": "contact@example.org",
  "googleAnalytics": {
    "measurementId": "G-XXXXXXXXXX"
  },
  "services": {
    "staticProd": "https://static.prod.example.org",
    "staticBase": "https://static.{env}.example.org",
    "orcidUpdater": "https://orcid-updater.{env}.example.org"
  },
  "app": {
    "orcid": {
      "placeholder": "Enter ORCID iD or ISNI",
      "helpText": "Enter a valid ORCID iD e.g. 0000-0002-1825-0097"
    }
  },
  "branding": {}
}
```

**Required to start the app:** `keycloak.url`, `keycloak.realm`, `keycloak.clientId`, `apiBaseUrl`, `environment`. If any is missing or invalid, the app shows an error banner instead of loading.

**Required for full functionality:** `supportEmail`, `services.staticProd`, `services.staticBase`, `app.orcid.placeholder`, `app.orcid.helpText`. If any is missing or invalid, the app still loads and shows a warning banner under the header.

URL fields must be absolute `http` or `https` URLs. See [Troubleshooting configuration banners](#troubleshooting-configuration-banners).

**No longer used:** `services.orcid`. It pointed the app at the central ORCID integration, which the app no longer calls. The app ignores it, so an existing `app-config.json` that still has it keeps working, and you can remove it when convenient.

**Optional fields:**
- `services.invite` — omit if the invite feature is disabled
- `services.orcidUpdater` — the base URL of your registration agency's ORCID updater, with no trailing slash. When set, the contributor form shows an optional email field for ORCID iDs, and the app asks the updater to invite the contributor after the RAiD is saved. Omit it if you do not run an updater: the field is then hidden and no invitation is sent. The updater accepts browser calls only from the app URL it is configured with (`ORCID_UPDATER_APP_BASE_URL`), so each environment needs its own updater address
- `googleAnalytics` — omit or leave empty if not used
- `branding` — omit entirely to use built-in defaults, or override individual fields

---

## AWS S3 + CloudFront

This is the current ARDC deployment method. The app is served as a static site from S3 via CloudFront.

### Prerequisites

- AWS CLI installed and configured
- Access to the target environment's S3 bucket and CloudFront distribution
- The correct `app-config.{env}.json` file

### Environment → Resource Mapping

| Environment | S3 Bucket | URL |
|-------------|-----------|-----|
| test | `test-raid-ui-deployment` | `https://app.test.raid.org.au` |
| demo | `demo-raid-ui-deployment` | `https://app.demo.raid.org.au` |
| stage | `stage-raid-ui-deployment` | `https://app.stage.raid.org.au` |
| prod | `prod-raid-ui-deployment` | `https://app.prod.raid.org.au` |

### Initial Deployment

**1. Build the app**
```sh
npm ci
npm run build
```

**2. Upload build artifacts to S3**
```sh
aws s3 sync dist/ s3://{env}-raid-ui-deployment/ --delete --exclude "app-config.json"
```

> `app-config.json` is excluded from `dist/` by the build and excluded from the sync — the S3 config is never overwritten by a deployment.

**3. Upload app-config.json (first time only)**
```sh
aws s3 cp config/app-config.{env}.json s3://{env}-raid-ui-deployment/app-config.json
```

**4. Invalidate CloudFront cache**
```sh
aws cloudfront create-invalidation \
  --distribution-id {DISTRIBUTION_ID} \
  --paths "/*"
```

**5. Verify**
```sh
curl https://app.{env}.raid.org.au/app-config.json
```

### Updating Config Only (no redeploy)

**1. Edit the config file**

Download, edit, and re-upload via AWS Console, or use CloudShell:
```sh
# In AWS CloudShell
aws s3 cp s3://{env}-raid-ui-deployment/app-config.json app-config.json
nano app-config.json
aws s3 cp app-config.json s3://{env}-raid-ui-deployment/app-config.json
```

**2. Invalidate CloudFront cache**
```sh
aws cloudfront create-invalidation \
  --distribution-id {DISTRIBUTION_ID} \
  --paths "/app-config.json"
```

Changes take effect on the next page load.

---

## Docker

For registration agencies deploying the app in a Docker container.

### Prerequisites

- Docker installed
- `app-config.json` prepared with your environment's values (use `public/app-config.json` as a template)

### Build the Image

```sh
docker build -t raid-agency-app:latest .
```

### Option A — Volume Mount (Recommended)

Place your `app-config.json` on the host machine and mount it into the container:

```sh
docker run -d \
  -p 80:80 \
  -v /path/to/your/app-config.json:/usr/share/nginx/html/app-config.json:ro \
  --name raid-agency-app \
  raid-agency-app:latest
```

Or using Docker Compose — uncomment Option A in `docker-compose.yaml`:

```yaml
services:
  raid-agency-app:
    image: raid-agency-app:latest
    ports:
      - "80:80"
    volumes:
      - ./app-config.json:/usr/share/nginx/html/app-config.json:ro
```

```sh
docker compose up -d
```

### Option B — External Config URL

If your config is hosted at an external URL (your own S3, CDN, or any HTTPS endpoint), pass it as an environment variable. Nginx will proxy `/app-config.json` to that URL:

```sh
docker run -d \
  -p 80:80 \
  -e APP_CONFIG_URL=https://your-storage.example.com/app-config.json \
  --name raid-agency-app \
  raid-agency-app:latest
```

Or using Docker Compose — uncomment Option B in `docker-compose.yaml`:

```yaml
services:
  raid-agency-app:
    image: raid-agency-app:latest
    ports:
      - "80:80"
    environment:
      APP_CONFIG_URL: https://your-storage.example.com/app-config.json
```

```sh
docker compose up -d
```

### Verify

```sh
curl http://localhost/app-config.json
```

### Updating Config Only (no redeploy)

**Option A:** Replace the file at the mounted host path — takes effect on next page load, no restart needed.

**Option B:** Update the file at the external URL — takes effect on next page load, no restart needed.

---

## Kubernetes

For registration agencies deploying the app in a Kubernetes cluster.

### Prerequisites

- `kubectl` configured for the target cluster
- `app-config.json` prepared with your environment's values
- Docker image pushed to a registry accessible by the cluster

### Option A — ConfigMap (Recommended)

**1. Create the namespace**
```sh
kubectl create namespace raid
```

**2. Create a ConfigMap from your config file**
```sh
kubectl create configmap raid-app-config \
  --from-file=app-config.json=/path/to/your/app-config.json \
  --namespace raid
```

**3. Create a deployment manifest (`deployment.yaml`)**
```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: raid-agency-app
  namespace: raid
spec:
  replicas: 1
  selector:
    matchLabels:
      app: raid-agency-app
  template:
    metadata:
      labels:
        app: raid-agency-app
    spec:
      containers:
        - name: raid-agency-app
          image: your-registry/raid-agency-app:latest
          ports:
            - containerPort: 80
          volumeMounts:
            - name: app-config
              mountPath: /usr/share/nginx/html/app-config.json
              subPath: app-config.json
      volumes:
        - name: app-config
          configMap:
            name: raid-app-config
---
apiVersion: v1
kind: Service
metadata:
  name: raid-agency-app
  namespace: raid
spec:
  selector:
    app: raid-agency-app
  ports:
    - port: 80
      targetPort: 80
  type: LoadBalancer
```

**4. Apply the manifest**
```sh
kubectl apply -f deployment.yaml
```

**5. Verify**
```sh
kubectl get pods -n raid
curl http://{EXTERNAL_IP}/app-config.json
```

### Option B — External Config URL

If your config is hosted at an external HTTPS URL, set `APP_CONFIG_URL` in the deployment:

```yaml
containers:
  - name: raid-agency-app
    image: your-registry/raid-agency-app:latest
    env:
      - name: APP_CONFIG_URL
        value: https://your-storage.example.com/app-config.json
```

### Updating Config Only (no pod restart required for Option B)

**Option A — Update the ConfigMap**
```sh
kubectl create configmap raid-app-config \
  --from-file=app-config.json=/path/to/your/updated/app-config.json \
  --namespace raid \
  --dry-run=client -o yaml | kubectl apply -f -
```

Kubernetes automatically propagates ConfigMap updates to mounted volumes within ~1 minute — no pod restart required. If you need the change to take effect immediately:
```sh
kubectl rollout restart deployment/raid-agency-app --namespace raid
kubectl rollout status deployment/raid-agency-app --namespace raid
```

**Option B — Update file at external URL**

Update the file at the external URL — takes effect on next page load, no pod restart needed.

---

## Quick Reference

| Deployment | Config location | Update without redeploy? |
|------------|-----------------|--------------------------|
| AWS S3 + CloudFront | S3 bucket root | Yes — upload + CloudFront invalidation |
| Docker volume mount | Host file path | Yes — replace file |
| Docker external URL | Any HTTPS URL | Yes — update file at URL |
| Kubernetes ConfigMap | ConfigMap + pod volume | Yes — update ConfigMap (auto-propagates ~1 min) |
| Kubernetes external URL | Any HTTPS URL | Yes — update file at URL |

---

## Troubleshooting configuration banners

The app checks `app-config.json` every time it loads. Banners name the affected fields only, never their values. The browser console logs the full detail.

**Red banner: "This site is not configured correctly"**

The app cannot start. Only a minimal header and the banner are shown, on every page.

- *"its configuration file could not be loaded"*: `/app-config.json` is missing, unreachable or not valid JSON. Behind CloudFront, a missing file returns the app's HTML page, which produces this message. Check with `curl https://app.<env>.<domain>/app-config.json`; it must return JSON.
- *"Missing: …" or "Invalid: …"*: a field required to start the app is absent, empty, or not a valid URL.

**Amber banner: "Some configuration is missing" (or "invalid")**

The app runs, but the listed features may not work. The banner appears under the header on every page. When signed out, the login page pauses with a **Continue to log in** button so the banner can be read.

**To fix either banner:** correct `app-config.json` for the environment using the steps above for your deployment type, then reload the page. No rebuild is needed.
