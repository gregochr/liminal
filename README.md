# Liminal

A sleep and wake app for one household. It plays a radio favourite on Sonos speakers and fades Philips Hue lights: down
at night, up in the morning. It runs unattended, so a failure at alarm time must never be silent, and Stop always works.

Liminal does not talk to Sonos or Hue itself. It uses the `sonos-service` and `hue-service` of
[home-control](https://github.com/gregochr/home-control) on the same machine.

- **Backend**: Spring Boot and Quartz, Java 25, PostgreSQL (H2 in development)
- **Frontend**: a React app that installs on a phone's home screen and receives alerts by Web Push

## Run it for development

You need JDK 25 and Node 26.

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=8081
```

```bash
cd frontend && npm install && npm run dev
```

Open `http://localhost:5173` and register. The database is in memory and is emptied on restart. Without the home-control
services on `127.0.0.1:8781` and `:8782` the app runs, but has nothing to play.

## Check a change

Docker must be running: one test starts PostgreSQL. Without Docker it is skipped on your machine and runs in CI.

```bash
./mvnw clean verify
```

```bash
cd frontend && npm ci && npm run lint && npm run test:coverage && npm run build
```

## Deploy

Liminal runs in Docker on the machine that runs home-control's `sonos-service` and `hue-service`.

### The settings

Put them in `.env` beside `docker-compose.yml`, and never commit it. The values below are placeholders.

```bash
JWT_SECRET=<a new random value of at least 32 bytes>
LIMINAL_SUBNET=<a free private subnet, in CIDR form>
LIMINAL_GATEWAY=<the gateway address of that subnet>
CLOUDFLARE_TUNNEL_TOKEN=<the tunnel's token>
VAPID_PUBLIC_KEY=<the push public key>
VAPID_PRIVATE_KEY=<the push private key>
```

- `JWT_SECRET` signs the sign-ins: `openssl rand -base64 48` makes one. The app refuses to start without it.
- The subnet is fixed so that the address the app calls never moves. From `LIMINAL_GATEWAY` compose sets
  `HOME_CONTROL_SONOS_URL` (port 8781) and `HOME_CONTROL_HUE_URL` (port 8782). Under the `prod` profile the app refuses
  to start without these two, so set them yourself if you run it some other way. Use an IP address: the services refuse
  a host name that is not on their list.
- The push key is a pair: `npx web-push generate-vapid-keys` makes one. Without it no alert reaches a phone.

[`CLAUDE.md`](CLAUDE.md#environment-variables) lists every variable.

### The first start on the new database

The move to home-control starts on an empty database, in a new volume (`liminal-pgdata-home-control`). Nothing is
carried over.

1. Set a **new** `JWT_SECRET`, also if you have one already. User ids start again at 1.
2. Add the other settings above.
3. Add the firewall rules that let `LIMINAL_SUBNET` reach ports 8781 and 8782 on the host:
   home-control's [`docs/SETUP.md`](https://github.com/gregochr/home-control/blob/main/docs/SETUP.md), section 5.
4. Start it:

   ```bash
   docker compose up -d --build
   ```

5. Register again, then choose the rooms, favourites and lights in Settings, and set the alarms.
6. On **each** phone, turn alerts on again in Settings and send a test alert. The new database holds no subscriptions.
7. Make the checks under "Going live" in home-control's `docs/STEP-9G.md`, section 4.

The old database volume is left alone; delete it when you are content.

Later updates are the `docker compose` command again. The compose file also publishes the app on port 8084 and the
database on port 5433 of the host: see "Known gaps" in [`CLAUDE.md`](CLAUDE.md#known-gaps-work-to-fix-not-accepted-debt).

## More

- [`CLAUDE.md`](CLAUDE.md): design, API, engineering standards and known gaps
- [`AGENTS.md`](AGENTS.md): how to review this code
- [`docs/engineering/test-standards.md`](docs/engineering/test-standards.md): how tests are written here
- `docs/STEP-9G.md` in home-control: the full specification
