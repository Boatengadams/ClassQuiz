# ClassQuiz on Railway

A second way to run ClassQuiz in production, next to the one-VPS Docker Compose setup in `../` (both are kept).
Railway runs three services in one project. Only "web" is public.

```
 browser ──HTTPS──▶ Railway edge (TLS, custom domain)
                         │ plain HTTP, X-Real-IP = client
                         ▼
                  web  (Caddy: the Preact build + /api proxy)          ← public, custom domain
                         │ http://backend.railway.internal:8080  (private network)
                         ▼
                  backend  (Spring Boot, prod profile)                 ← private only
                         │ jdbc:mariadb://mariadb.railway.internal:3306
                         ▼
                  mariadb  (mariadb:11.4 + volume + volume backups)    ← private only
```

| Service | Source | Public? |
| --- | --- | --- |
| `mariadb` | Docker image `mariadb:11.4` | no |
| `backend` | GitHub `Boatengadams/ClassQuiz`, branch `backend`, the repo's `Dockerfile` | no |
| `web` | GitHub `Boatengadams/ClassQuiz`, branch `frontend`, root `Frontend/`, `deploy/railway/Dockerfile` | **yes**, custom domain |

Railway facts this setup relies on (docs.railway.com, checked 6 Dec 2026):
- The edge terminates TLS and sends `X-Real-IP` (the client address) and `X-Forwarded-Proto: https`. It does not
  document `X-Forwarded-For`.
- HTTP responses are closed after **15 minutes** even while data flows, and after 5 minutes without data. Live
  streams (SSE) reconnect by themselves (see "Live streams" below).
- Services reach each other at `<service-name>.railway.internal` over plain HTTP. Projects created after
  16 Oct 2025 get IPv4 and IPv6 on the private network.
- Dockerfile cache mounts need a per-service id (`id=s/<service-id>-…`). The repo's `Dockerfile` uses none, so
  Railway and Docker Compose build the same file.

Never paste secret values into chat, tickets or commits. Type them into Railway's variable editor only.

**Already running `mariadb` and `backend`?** Check them against sections 2 and 3 (private only, one replica, the
variables), then go on with section 4 (the web service and the custom domain) and section 6 (the startup check).

---

## 1. Project and region

1. Railway → **New Project** → **Empty project**. Name it `classquiz`. Use a new project (created after
   16 Oct 2025), so the private network has IPv4 as well as IPv6.
2. For **each** service below, open **Settings → Deploy → Regions** and choose **EU West Metal (Amsterdam,
   Netherlands)** (`europe-west4-drams3a`). Keep **1 replica**: login limits, check-in flags, stream tickets and
   live streams are kept in one server's memory.
3. Leave **Serverless** (app sleeping) **off** for `backend` and `mariadb`.

## 2. `mariadb` (private only)

1. **+ Create → Docker Image** → `mariadb:11.4`. Rename the service to `mariadb` (the name becomes its private
   host name `mariadb.railway.internal`).
2. **+ Volume** on the service, mount path **`/var/lib/mysql`**.
3. **Variables** (names only here; generate each password with `openssl rand -base64 32` on your own machine):
   - `MARIADB_ROOT_PASSWORD`
   - `MARIADB_DATABASE` = `classquiz`
   - `MARIADB_USER` = `classquiz`
   - `MARIADB_PASSWORD`
4. **Settings → Networking:** don't generate a domain and don't add a TCP proxy. It stays private.
5. **Backups tab** (on the service with the volume): turn on **Daily** (kept 6 days) and **Weekly** (kept
   27 days). Railway snapshots the whole volume. Restores go back into the same project and environment.
6. Once the app is live, make **one test restore**: take a manual backup, restore it, and check that the app
   still signs in and shows the courses.

## 3. `backend` (private only)

1. **+ Create → GitHub Repo** → `Boatengadams/ClassQuiz`. Rename the service to `backend`.
2. **Settings → Source:** branch **`backend`**, root directory empty (the repo root). Railway builds the
   repo's `Dockerfile`; no `RAILWAY_DOCKERFILE_PATH` is needed.
3. **Variables:**

   | Name | Value |
   | --- | --- |
   | `SPRING_PROFILES_ACTIVE` | `prod` (**only** `prod`; never add `dev`) |
   | `SPRING_SQL_INIT_MODE` | `never` |
   | `DB_URL` | `jdbc:mariadb://${{mariadb.RAILWAY_PRIVATE_DOMAIN}}:3306/${{mariadb.MARIADB_DATABASE}}` |
   | `DB_USER` | `${{mariadb.MARIADB_USER}}` |
   | `DB_PASSWORD` | `${{mariadb.MARIADB_PASSWORD}}` |
   | `JWT_SECRET` | a new value, at least 32 random bytes (`openssl rand -base64 48`) |
   | `APP_FRONTEND_ORIGIN` | `https://<your domain>` |
   | `ADMIN_EMAIL` | the first admin's email |
   | `ADMIN_INITIAL_PASSWORD` | a strong password; change it after the first sign-in |
   | `GOOGLE_CLIENT_ID` | from Google Cloud |
   | `GOOGLE_CLIENT_SECRET` | from Google Cloud |
   | `APP_AI_PROVIDER` | `claude` (the default) or `gemini` |
   | `ANTHROPIC_API_KEY` or `GEMINI_API_KEY` | the key for the chosen provider (**required**: the app won't start without it) |
   | `PORT` | `8080` |
   | `TZ` | `UTC` |

   Optional error tracking: `SENTRY_DSN` and `SENTRY_ENVIRONMENT` (defaults to `production`). Leave the DSN empty
   or unset to keep Sentry disabled. Error reports are scrubbed of request and user data.

   Optional web push (B40): `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY` and `VAPID_SUBJECT` (a `mailto:` or `https:`
   contact, e.g. `mailto:ops@<your domain>`). Set all three or none: without them push is off and the app hides
   every notification option; set but not a matching pair, push is also off and the log says so (never the keys).
   Generate the pair once on your own computer; the private key goes to a file only you can read and is never
   printed or committed:

   ```bash
   umask 077 && openssl ecparam -name prime256v1 -genkey -noout -out vapid.pem
   openssl ec -in vapid.pem -pubout -outform DER 2>/dev/null | tail -c 65 | base64 | tr '/+' '_-' | tr -d '=\n'
   openssl ec -in vapid.pem -outform DER 2>/dev/null | tail -c +8 | head -c 32 | base64 | tr '/+' '_-' | tr -d '=\n' > vapid-private.txt
   ```

   The second line prints the public key (`VAPID_PUBLIC_KEY`); paste the contents of `vapid-private.txt` into
   `VAPID_PRIVATE_KEY`, then delete both files or keep them in your password manager. Changing the keys later
   means every device has to turn notifications on again.

   Optional: `APP_AI_GEMINI_MODEL`, `APP_AI_MONTHLY_CAP` (30), `APP_AI_DAILY_ATTEMPTS` (20), `APP_RETENTION_DAYS`
   (400). **Leave an optional variable out rather than empty:** an empty value replaces the app's default, and an
   empty `APP_RETENTION_DAYS` stops the app from starting. Don't set `APP_CAMPUS_CIDRS`.
4. **Settings → Networking:** no public domain. `web` reaches it at `backend.railway.internal:8080`.
5. **Settings → Deploy → Resource limits:** 1 vCPU and **1 GB** memory are enough. The JVM sizes its heap to
   75 % of the limit, and Railway bills memory in use.
6. **Settings → Deploy → Healthcheck path:** `/api/health`. The API's public health route checks the database and
   returns only its up/down status.
7. Before deploying, open **Admin → Lectures** and confirm there is no open lecture session. A restart closes
   existing live streams and can interrupt students answering a lap; schedule deployments between lectures.

## 4. `web` (public, custom domain)

1. **+ Create → GitHub Repo** → `Boatengadams/ClassQuiz` again. Rename the service to `web`.
2. **Settings → Source:** branch **`frontend`**, root directory **`Frontend`**.
3. **Variables:**

   | Name | Value |
   | --- | --- |
   | `RAILWAY_DOCKERFILE_PATH` | `deploy/railway/Dockerfile` |
   | `PORT` | `8080` |
   | `API_UPSTREAM` | `${{backend.RAILWAY_PRIVATE_DOMAIN}}:8080` |

   Railway's docs don't say whether the Dockerfile path is relative to the root directory. If the build can't
   find it, use `Frontend/deploy/railway/Dockerfile`.
4. What the image does (`Frontend/deploy/railway/Caddyfile` on branch `frontend`):
   - listens on plain HTTP `:$PORT` (Railway terminates TLS);
   - serves the Vite build with the SPA fallback and long-lived caching for `/assets/*`;
   - proxies `/api/*` to `API_UPSTREAM` with a **2 MiB** body limit, and `POST /api/ai/questions` with **21 MiB**;
   - flushes at once (`flush_interval -1`), so SSE isn't buffered;
   - sets `X-Forwarded-For` to the edge's `X-Real-IP` (dropping anything the client sent) and
     `X-Forwarded-Proto` to `https`, so the API sees the real client and builds `https://` OAuth redirect URIs.
5. **Settings → Networking → Custom Domain:** add your domain, target port **8080**. Create the DNS records
   Railway shows (a CNAME, plus a TXT record for verification) at your DNS provider. Railway issues the
   certificate.
6. **Settings → Deploy → Healthcheck path:** `/`.
7. Google Cloud: add the redirect URI `https://<your domain>/api/login/oauth2/code/google` (rollout item 7).

## 5. How the API trusts the proxy

The prod profile (`src/main/resources/application-prod.properties`) uses `server.forward-headers-strategy=native`
and trusts forwarded headers only from private addresses (`10/8, 172.16/12, 192.168/16, 100.64/10, fc00::/7`,
loopback). On Railway the only private caller is `web`, whose `X-Forwarded-For` holds just the edge's
`X-Real-IP`. A public address can never set the client address. Tested in `RailwayProxyTrustTest`.

## 6. Startup check

After the first deploy, and after every deploy that changes the setup:

1. **Logs.** `mariadb` is running. `backend` shows `Started QuizApplication` and no `ClassQuiz cannot start`.
   `web` shows no errors.
2. **Only `web` is public.** Under Settings → Networking, `mariadb` and `backend` have no domain and no TCP proxy.
3. **From your laptop** (replace `DOMAIN`):

   ```sh
   D=https://DOMAIN
   code() { curl -s -o /dev/null -w '%{http_code}\n' "$@"; }
   code "$D/"                                   # 200: the web app
   code "$D/lecturer/reports"                   # 200: SPA fallback
   code "$D/api/courses"                        # 401: the API answers through web
   code -X POST "$D/api/dev/test-login"         # 404: the dev profile is off  ← must be 404
   head -c 3000000 /dev/zero | tr '\0' a | code -X POST -H 'Content-Type: application/json' --data-binary @- "$D/api/auth/login"   # 413
   curl -s -o /dev/null -D - "$D/api/oauth2/authorization/google" | grep -io 'redirect_uri=https%3a[^&]*'   # https:// redirect
   ```

4. **The API sees the real client.** This uses an email that doesn't exist, so nobody is locked out; the block
   lifts after 15 minutes. Every attempt forges a different `X-Real-IP` and `X-Forwarded-For`:

   ```sh
   E="probe-$RANDOM@example.invalid"
   for i in $(seq 1 11); do
     curl -s -o /dev/null -w '%{http_code} ' -X POST -H 'Content-Type: application/json' \
       -H "X-Real-IP: 198.51.100.$i" -H "X-Forwarded-For: 198.51.100.$i" \
       -d "{\"email\":\"$E\",\"password\":\"wrong-password-1\"}" "$D/api/auth/login"
   done; echo
   ```

   Expected: ten `401` then **`429`**. The forged headers were dropped, and all attempts counted against your real
   address. If the 11th is `401`, Railway's edge passed a client's `X-Real-IP` through: stop and report it (the
   per-email slowdown still applies, but the per-address limit could be dodged).
5. **Live streams.** Open a lecture's live view and leave it open for over 15 minutes. It may show
   "reconnecting" for a moment when Railway closes the stream, then carries on with the current numbers.

## 7. Live streams and the 15-minute limit

Railway closes every HTTP response after 15 minutes, including SSE. The client handles it: on any error it
closes the stream, fetches a **new** one-time ticket and reconnects after 0.5 s, then 1 s, 2 s and at most 3 s
between tries. Every new connection starts with a `snapshot` of the current state, so nothing is lost (unlocked
laps, the end of the quiz, the headcount). The API sends a keep-alive every 15 s, so the 5-minute idle limit
never applies. Tested in `QuizPlayApiTest` (a reconnect gets the missed state) and in the frontend's e2e test
(a forced disconnect).

## 8. Cost estimate and a hard usage limit

Railway bills what the services actually use (docs.railway.com/reference/pricing/plans, 6 Dec 2026):
RAM **$10 per GB-month**, CPU **$20 per vCPU-month**, volumes **$0.15 per GB-month**, egress **$0.05 per GB**.
Builds are free. The Hobby plan is $5 a month and includes $5 of usage. Pro is $20 and includes $20.

A rough month for one department (about 20 lectures of up to 500 students):

| Item | Typical use | Per month |
| --- | --- | --- |
| `backend` RAM | ~0.6 GB (JVM, mostly idle) | ~$6.00 |
| `backend` CPU | ~0.05 vCPU on average (busy only in lectures) | ~$1.00 |
| `mariadb` RAM + CPU | ~0.25 GB, ~0.01 vCPU | ~$2.70 |
| `web` RAM + CPU | ~0.03 GB (Caddy) | ~$0.30 |
| Volume | 1 GB, plus backup snapshots | ~$0.50 |
| Egress | ~0.5 GB per lecture (app load, API, streams) × 20 | ~$0.50 |
| **Usage** | | **~$11** |

On **Hobby** that is about **$11–15 a month** ($5 plan with $5 included, plus the rest). On Pro it stays $20
while usage is under $20. These are estimates: check **Workspace → Usage** after the first weeks of lectures.
The VPS load test (rollout item 9) is a separate, temporary project, billed while it runs. Delete it afterwards.

**Set a hard limit** (minimum $10), so a mistake can't run up a bill:

1. Open **https://railway.com/workspace/usage** (or switch to the right workspace; you must be a workspace admin).
2. **Set Usage Limits** → **Custom email alert** (soft limit) **$20**, **Hard limit** **$30**.
3. Or with the CLI: `railway usage limit set --target workspace --soft 20 --hard 30`.

Railway emails at 75 %, 90 % and 100 %. **At the hard limit every service is taken offline**, including during a
lecture, until you raise or remove the limit (the services then redeploy by themselves). Keep the hard limit
well above the normal bill.
