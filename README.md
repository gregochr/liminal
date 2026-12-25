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

Put the settings in `.env` beside `docker-compose.yml` (never commit it): `JWT_SECRET`, `LIMINAL_SUBNET`,
`LIMINAL_GATEWAY`, `CLOUDFLARE_TUNNEL_TOKEN`, and for phone alerts `VAPID_PUBLIC_KEY` and `VAPID_PRIVATE_KEY`.
[`CLAUDE.md`](CLAUDE.md#environment-variables) says what each one is.

```bash
docker compose up -d --build
```

The host's firewall must let the app's subnet reach ports 8781 and 8782.

## More

- [`CLAUDE.md`](CLAUDE.md): design, API, engineering standards and known gaps
- [`AGENTS.md`](AGENTS.md): how to review this code
- [`docs/engineering/test-standards.md`](docs/engineering/test-standards.md): how tests are written here
- `docs/STEP-9G.md` in home-control: the full specification
