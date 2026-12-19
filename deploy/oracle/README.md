# Moving ClassQuiz from Railway to Oracle Cloud

**Starting fresh, with no data to move?** Use the checklist: [TO-DO-from-railway-to-oracle.md](TO-DO-from-railway-to-oracle.md).

The database, the API and the web app move together onto **one Oracle server**, using the Docker Compose setup in
`deploy/`. Railway keeps running until the new server is checked, and stays as the way back for a week after.

```
 browser ──HTTPS──▶ Oracle server: caddy (web app, certificate, /api) ─▶ app (API) ─▶ db (MariaDB)
                                                                         backup ─▶ off-site bucket (encrypted)
```

Never paste passwords, keys or student data into chat, tickets or commits.

## 1. Do this before January: your own domain

Passkeys belong to the web address they were made on. Anything on `*.up.railway.app` belongs to Railway and can't
point to Oracle, so **if the address changes, every student's passkey stops working**. Installed apps and
notifications are tied to the address too, and students must set them up again.

1. Buy a domain, or ask the university for a subdomain.
2. Add it to the Railway `web` service (`../railway/README.md`, section 4), set `APP_FRONTEND_ORIGIN` on `backend` to
   it, and add `https://DOMAIN/api/login/oauth2/code/google` to the Google sign-in client.
3. Students who already have a passkey need an admin to reset it (Admin → student → Reset passkeys), because a
   student can't remove a passkey that no longer works. The fewer students have linked, the less work this is, so do
   it early.

After that, the move to Oracle keeps the address, and students notice only the downtime.

## 2. The server

Free limits from Oracle's page, read 19 Dec 2026 (they were halved in 2026, so check again):
<https://docs.oracle.com/en-us/iaas/Content/FreeTier/resourceref.htm>

| | Always Free |
| --- | --- |
| Arm server (`VM.Standard.A1.Flex`) | 2 CPUs and 12 GB memory in total |
| Disk | 200 GB in total |
| Traffic out | 10 TB a month |
| Object storage | 20 GB, 50,000 requests a month |

- **The home region can't be changed later**, and free servers exist only there. Choose one near Ghana with Arm
  capacity.
- **Oracle may take back idle free servers:** for 7 days, processor (95th percentile), network and memory use all
  under 20 %. ClassQuiz uses about 0.5 GB at rest, so on 12 GB it counts as idle in a vacation. Oracle's page doesn't
  say whether paid ("Pay As You Go") accounts are exempt; ask Oracle before relying on it. Either way, keep the
  off-site backup and an uptime monitor on `/api/health`.

Create the server:

1. Image **Ubuntu 24.04 (aarch64)**, shape `VM.Standard.A1.Flex`, 2 CPUs, 6 to 12 GB, boot disk 50 GB or more, with
   your own SSH key.
2. Give it a **reserved public IPv4 address**, so it keeps the address after a rebuild.
3. Security list, inbound: TCP 80 and 443 and UDP 443 from anywhere; TCP 22 only from your own address. Never 3306
   or 8080.
4. Oracle's Ubuntu images also have their own firewall, which refuses most ports:

   ```sh
   sudo iptables -I INPUT 5 -p tcp -m multiport --dports 80,443 -j ACCEPT
   sudo iptables -I INPUT 5 -p udp --dport 443 -j ACCEPT
   sudo iptables -L INPUT -n --line-numbers   # the two lines must be above REJECT
   sudo netfilter-persistent save
   ```

   Save **before** installing Docker, so Docker's own rules aren't saved too.
5. Install Docker Engine with the Compose plugin (docs.docker.com/engine/install/ubuntu), and turn on automatic
   security updates (`unattended-upgrades`).

## 3. Install ClassQuiz

```sh
sudo mkdir -p /opt/classquiz && sudo chown "$USER" /opt/classquiz
git clone --branch backend --single-branch https://github.com/Boatengadams/ClassQuiz.git /opt/classquiz
cd /opt/classquiz/deploy && cp .env.example .env && chmod 600 .env && nano .env
```

On your computer, from the `frontend` branch, build the web app and copy it over:

```sh
cd Frontend && pnpm build && rsync -a --delete dist/ SERVER:/opt/classquiz/deploy/frontend-dist/
```

What to put in `.env`:

| Copy from Railway | Why |
| --- | --- |
| `JWT_SECRET` | people stay signed in |
| `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY`, `VAPID_SUBJECT` | notifications keep working |
| `DB_NAME`, `DB_USER` | the same **user name** is required: the database's triggers and view belong to it |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, the AI provider and key, `SENTRY_DSN` | the same services |

`DOMAIN` is the domain from section 1. Make new values for `MARIADB_ROOT_PASSWORD` and `DB_PASSWORD`
(`openssl rand -hex 24`).

## 4. Backups

Put the bucket and the **public** age key in `.env` (`BACKUP_...`). Any S3-compatible bucket works, such as the one
Railway's backup uses. A bucket outside Oracle also survives losing the Oracle account.

Make the key on your computer with a **classic** key; the backup image's `age` can't use the newer `age1pq...` keys:

```sh
age-keygen -pq=false -o identity.txt     # older age versions: leave out -pq=false
```

Keep `identity.txt` in your password manager, never on the server. Without it no backup can be opened.

Test it, then run it nightly (`crontab -e`):

```sh
cd /opt/classquiz/deploy && docker compose run --rm -T backup; echo "exit $?"      # must be 0
```

```cron
30 1 * * * cd /opt/classquiz/deploy && docker compose run --rm -T backup >> $HOME/classquiz-backup.log 2>&1
```

## 5. Rehearse (a week before)

Use made-up data (`load/seed.sql`) and the name `staging.DOMAIN` (the load test needs `staging` in it), with `SPRING_PROFILES_ACTIVE=prod,dev`. Run
the full-hall load test (`load/README.md`), then delete the data and the dev profile:

```sh
docker compose down -v      # deletes this server's database: rehearsal only
```

## 6. Moving day (no lectures; allow 2 hours)

1. The day before, lower the domain's DNS time-to-live to 300 seconds.
2. Check **Admin → Lectures**: nothing open. Tell lecturers.
3. **Stop the Railway `backend` service.** Nothing may be written to the old database from here on.
4. Run the Railway backup once. In a shell on Railway's `mariadb`, run `oracle/counts.sh` and keep the output.
5. On the new server, start only the database: `docker compose up -d --wait db`
6. From your computer, restore. The opened copy goes straight over SSH and is never saved to a disk:

   ```sh
   age -d -i identity.txt classquiz-DATE.sql.gz.age | ssh SERVER /opt/classquiz/deploy/oracle/restore.sh
   ```

7. **Every table's count must match step 4.** If not, stop and start Railway again.
8. Point the domain's `A` record at the server's address. Add **no `AAAA` record**: over IPv6 Docker can hide the
   visitor's address, which the sign-in limits need.
9. Start everything: `docker compose up -d --build --wait && docker compose ps`. The first build takes several minutes.
10. Run the checks in section 7, then one backup.

**Going back:** until people use the new server, point the DNS back and start Railway's `backend`. After new data is
saved on Oracle, going back loses that data unless it is first backed up and restored to Railway.

## 7. Checks

```sh
D=https://DOMAIN
code() { curl -s -o /dev/null -w '%{http_code}\n' "$@"; }
code "$D/"                              # 200
code "$D/lecturer/reports"              # 200
code "$D/api/health"                    # 200
code "$D/api/courses"                   # 401
code -X POST "$D/api/dev/test-login"    # 404: the dev profile is off
```

- The forged-address test in `../railway/README.md`, section 6, step 4: ten `401`, then `429`.
- From your computer, `nc -zv -w 3 SERVER 3306` and `8080` must both fail.
- By hand: a lecturer signs in; a student signs in with Google and with their **existing** passkey; a test lecture,
  check-in and quiz; a notification arrives; a report downloads.
- `docker compose logs app | grep '"level":"ERROR"'` shows nothing unexpected.

## 8. Afterwards

- **Updates** (never during a lecture): run a backup, `git pull`, then `docker compose up -d --build --wait`. Web app:
  build and `rsync` as in section 3.
- **After 7 good days:** one more backup, then delete the Railway services and volume. They hold student data.
- Update the privacy notice if it names where the data is kept.
