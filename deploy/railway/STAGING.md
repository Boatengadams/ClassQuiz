# Railway staging environment

Create a separate Railway environment named `staging` in the ClassQuiz project before running B32. It must have
its own backend service, MariaDB service, and web domain; do not clone production data or attach production's
database. Use synthetic data only.

## Configure

1. Create a Railway environment named `staging` and add a MariaDB service dedicated to it.
2. Create the backend service from the backend repository and deploy the same application image/configuration
   used by production. Set `SPRING_PROFILES_ACTIVE=prod,dev`; the `dev` profile is required for the synthetic
   `/api/dev/test-login` users used by the load scripts. Configure database host, port, name, username and
   password using this staging database's Railway references. Set the remaining required backend secrets to
   staging-specific values; never reuse production credentials.
3. Give the backend a staging-only public domain and set its frontend-origin/CORS value to the staging web
   domain. Health checks should use `/api/health`.
4. Create the web service with a distinct staging domain and point its API proxy/configuration at the staging
   backend. Keep the staging domain visibly distinct from production.
5. Confirm the running backend uses the `prod,dev` profiles, its health route responds, and its DB hostname
   belongs to the staging database before loading any rows.

## Data and load runs

Load `load/seed.sql` into the staging database only. The seed creates a fake course, hall and 500 synthetic
students. Run [`../../load/hall.js`](../../load/hall.js) against the staging hostname only with
`ALLOW_STAGING=1`; its guard rejects arbitrary non-local targets and the production hostname. Clean up with
`load/cleanup.sql` after each run. Never import real register rows, student data, attendance records, or backups
into staging. Do not run load scripts against production under any circumstances.

Delete the staging environment when it is no longer needed, following the project owner's Railway retention
requirements.
