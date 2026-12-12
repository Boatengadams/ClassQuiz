# Full-hall load test

`hall.js` exercises the check-in, quiz answer and server-sent event paths. Run it only against the local
development stack or a separately provisioned Railway `staging` environment. Never point it at production.
The script rejects non-local URLs unless the URL has a staging hostname and `ALLOW_STAGING=1` is set; it also
rejects the production ClassQuiz hostname unconditionally.

## Local 50-student dry run

Prerequisites: start MariaDB in the `classquiz-db` Docker container (port `127.0.0.1:3307`), run the API with
`SPRING_PROFILES_ACTIVE=prod,dev`, install k6, and ensure the dev admin is `admin@classquiz.local` (or set
`STAFF_EMAIL`). Do not read or copy credentials from `.env` files.

From the backend checkout, seed the local database, then run:

```sh
mariadb --protocol=tcp -h 127.0.0.1 -P 3307 -u "$DB_USER" -p "$DB_NAME" < load/cleanup.sql
mariadb --protocol=tcp -h 127.0.0.1 -P 3307 -u "$DB_USER" -p "$DB_NAME" < load/seed.sql
k6 run -e BASE_URL=http://127.0.0.1:8080 -e STUDENTS=50 load/hall.js
```

The commands prompt for the database password. Set the database connection variables in the invoking shell
without displaying their values. The test creates a lecture and load students' check-ins, answers and streams.
After k6 exits, remove the test data:

```sh
mariadb --protocol=tcp -h 127.0.0.1 -P 3307 -u "$DB_USER" -p "$DB_NAME" < load/cleanup.sql
```

The cleanup query prints counts for load-prefixed rows; each should be zero. Cleanup intentionally leaves the
insert-only audit log intact.

## Full 500-student run

The default is 500 students and 120 seconds for check-in. Use the same command without `STUDENTS=50`. Thresholds
require p95 under 500 ms for check-ins, lap fetches and answers, zero failed HTTP requests, and zero streams
dropped before the script closes the lecture. The script uses two laps of ten questions, posts each answer at a
random time in the question's ten-second window, and keeps play and lecturer streams open until controlled
shutdown. It reports check-in, lap and answer totals during teardown.

For staging, follow [`deploy/railway/STAGING.md`](../deploy/railway/STAGING.md), seed only synthetic load data,
then set `ALLOW_STAGING=1` explicitly in the k6 invocation. The staging hostname must contain a `staging`
label. Do not use real student data.
