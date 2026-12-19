# To do: from Railway to Oracle

Tick each box as you go. This is for a **fresh start**: Railway holds only test accounts (19 Dec 2026), so no data is
moved. If real students join on Railway first, follow `README.md` (same folder), sections 1 and 6, instead.

Replace these everywhere:
- `DOMAIN`: your own domain, such as `classquiz.com`
- `SERVER`: your server's login, such as `ubuntu@IP`

**Type passwords and keys only into the `.env` file on the server.** Never put them in chat, email or Git.

## 1. Before you start

- [ ] Get a domain, or ask KNUST for a subdomain. Student passkeys are tied to it, so it can't change later.
- [ ] Create an Oracle Cloud account. Choose the region carefully: it can't be changed later.
- [ ] Ask Oracle whether a paid account stops them taking back an idle free server.
- [ ] Get an S3-compatible storage bucket for backups, preferably outside Oracle.
- [ ] Decide on tasks B51 (late answers) and B52 (one phone per student) in `TASKS.md`, and have them built.
- [ ] Push `backend` and `frontend` to GitHub.

## 2. Create the server

Details: `README.md`, section 2.

- [ ] Ubuntu 24.04 (aarch64), shape `VM.Standard.A1.Flex`, 2 CPUs, 6 to 12 GB memory, 50 GB disk or more.
- [ ] Add your SSH key and a **reserved** public IPv4 address.
- [ ] Oracle security list: TCP 80 and 443 and UDP 443 from anywhere; TCP 22 only from your own address.
- [ ] Open the server's own firewall, **before installing Docker**:

  ```sh
  sudo iptables -I INPUT 5 -p tcp -m multiport --dports 80,443 -j ACCEPT
  sudo iptables -I INPUT 5 -p udp --dport 443 -j ACCEPT
  sudo iptables -L INPUT -n --line-numbers   # the two new lines must be above REJECT
  sudo netfilter-persistent save
  ```

- [ ] Install Docker Engine with the Compose plugin: <https://docs.docker.com/engine/install/ubuntu/>
- [ ] At your domain provider, add two `A` records to the server's address: `DOMAIN` and `staging.DOMAIN`. Add no
  `AAAA` record.

## 3. Install it for testing

- [ ] On the server:

  ```sh
  sudo mkdir -p /opt/classquiz && sudo chown "$USER" /opt/classquiz
  git clone --branch backend --single-branch https://github.com/Boatengadams/ClassQuiz.git /opt/classquiz
  cd /opt/classquiz/deploy && cp .env.example .env && chmod 600 .env && nano .env
  ```

- [ ] In `.env`, for testing:
  - `DOMAIN=staging.DOMAIN` (the load test only runs on a `staging` address)
  - `SPRING_PROFILES_ACTIVE=prod,dev` (**testing only:** it lets anyone sign in without a password)
  - `DB_NAME` and `DB_USER`: `classquiz`
  - `MARIADB_ROOT_PASSWORD` and `DB_PASSWORD`: a different `openssl rand -hex 24` for each
  - `JWT_SECRET`: `openssl rand -hex 32`
  - `ADMIN_EMAIL`, `ADMIN_INITIAL_PASSWORD`: your first admin account
  - the Google values, and the AI provider with its key
- [ ] In Google Cloud, add both redirect addresses:
  - `https://staging.DOMAIN/api/login/oauth2/code/google`
  - `https://DOMAIN/api/login/oauth2/code/google`
- [ ] On your computer, build the web app and copy it over:

  ```sh
  cd ~/Desktop/ClassQuiz/Frontend && pnpm build
  rsync -a --delete dist/ SERVER:/opt/classquiz/deploy/frontend-dist/
  ```

- [ ] On the server, start it. The first time takes several minutes:

  ```sh
  cd /opt/classquiz/deploy && docker compose up -d --build --wait && docker compose ps
  ```

## 4. Test it (made-up students only)

- [ ] Open `https://staging.DOMAIN` and sign in as the admin.
- [ ] With your own accounts: make a course, a venue and a quiz; link a student; add a passkey; check in; play the
  quiz; download the report.
- [ ] Full-hall load test. On the server, load 500 made-up students:

  ```sh
  cd /opt/classquiz/deploy
  cat ../load/cleanup.sql ../load/seed.sql | docker compose exec -T db sh -c 'MYSQL_PWD="$MARIADB_PASSWORD" mariadb -u"$MARIADB_USER" "$MARIADB_DATABASE"'
  ```

  On your computer (needs k6):

  ```sh
  cd ~/Desktop/ClassQuiz/backend_DB
  k6 run -e BASE_URL=https://staging.DOMAIN -e ALLOW_STAGING=1 -e STAFF_EMAIL=YOUR_ADMIN_EMAIL load/hall.js
  ```

  It must end with no failed thresholds.

## 5. Start clean

- [ ] Delete all the test data. **This erases the whole database. Never run it once real students have joined.**

  ```sh
  cd /opt/classquiz/deploy && docker compose down -v
  ```

- [ ] In `.env`, change `DOMAIN` to your real domain and make `SPRING_PROFILES_ACTIVE` **empty**.
- [ ] Web push, if you want it: new `VAPID_...` keys (`../railway/README.md`, section 3).
- [ ] Start again: `docker compose up -d --wait`
- [ ] From your computer, check it:

  ```sh
  D=https://DOMAIN
  code() { curl -s -o /dev/null -w '%{http_code}\n' "$@"; }
  code "$D/"                              # 200
  code "$D/api/health"                    # 200
  code "$D/api/courses"                   # 401
  code -X POST "$D/api/dev/test-login"    # 404: stop if it is anything else
  ```

- [ ] Sign in as the admin and change the first password.

## 6. Backups (before any real student joins)

- [ ] On your computer, make the backup key and store `identity.txt` in your password manager. Without it, no backup
  can be opened:

  ```sh
  age-keygen -pq=false -o identity.txt
  ```

- [ ] Put the **public** key (`age1...`) and the bucket settings in `.env` (`BACKUP_...`).
- [ ] Run one, and check that a file reaches the bucket:

  ```sh
  cd /opt/classquiz/deploy && docker compose run --rm -T backup; echo "exit $?"   # must be 0
  ```

- [ ] Run it every night (`crontab -e`):

  ```cron
  30 1 * * * cd /opt/classquiz/deploy && docker compose run --rm -T backup >> $HOME/classquiz-backup.log 2>&1
  ```

- [ ] Restore one backup somewhere else, with `restore.sh`, to prove it works.
- [ ] Set up an uptime monitor on `https://DOMAIN/api/health`.

## 7. Let students in

- [ ] In Google Cloud, publish the app. In "Testing" mode only the users you list can sign in.
- [ ] Check that the privacy notice says where the data is kept.
- [ ] Start with one small class. Watch one full lecture.
- [ ] Open it to everyone.
- [ ] Delete the Railway project, the old Railway address in Google Cloud and the `staging.DOMAIN` record.

## Updating it later (never during a lecture)

```sh
cd /opt/classquiz/deploy
docker compose run --rm -T backup && git pull && docker compose up -d --build --wait
```

For the web app, repeat the build and copy from section 3.
