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

Copy [`.env.example`](.env.example) to `.env` beside `docker-compose.yml`, fill it in, and never commit it.

```bash
cp .env.example .env
```

- `JWT_SECRET` signs the sign-ins: `openssl rand -base64 48` makes one. The app refuses to start without it.
- `DB_PASSWORD` is the database's: `openssl rand -hex 32` makes one. Compose does not start without it, and the app
  refuses the old default that was once in `docker-compose.yml`. PostgreSQL takes it when it first makes the volume; a
  later change also needs `ALTER USER` in the database.
- The subnet is fixed so that the address the app calls never moves. From `LIMINAL_GATEWAY` compose sets
  `HOME_CONTROL_SONOS_URL` (port 8781) and `HOME_CONTROL_HUE_URL` (port 8782). Under the `prod` profile the app refuses
  to start without these two, so set them yourself if you run it some other way. Use an IP address: the services refuse
  a host name that is not on their list.
- The push key is a pair: `npx web-push generate-vapid-keys` makes one. Without it no alert reaches a phone.

[`CLAUDE.md`](CLAUDE.md#environment-variables) lists every variable.

### Replacing an older copy on the same box

An older copy of liminal and this one have the same compose project name and both use port 8084, so stop the old one
first. In the old folder, here `~/liminal`, run this **without** `-v`, which keeps its database volume. It also removes
the old network, which must happen or the fixed subnet cannot be applied:

```bash
docker compose down
```

Keep the old app image under a name of its own, as building the new copy takes the name `liminal-app`:

```bash
docker image tag liminal-app liminal-app-old
```

Move the old folder aside:

```bash
mv ~/liminal ~/liminal-old
```

Clone the repository fresh, over SSH:

```bash
git clone git@github.com:gregochr/liminal.git ~/liminal
```

Do not copy the old `.env`: make a new one from `.env.example`. Only the tunnel token may be reused, and only if it is
liminal's own tunnel.

**The tunnel.** Liminal runs its own `cloudflared` container and must have a tunnel of **its own**. Never give it the
token of a `cloudflared` that already serves other sites on the box: Cloudflare would spread every site's requests over
both, and the other sites' requests would fail in the container, which cannot reach them. If the public hostname is a
route of the box's own tunnel, then in the Cloudflare dashboard delete it there and add it to liminal's tunnel with the
service `http://app:8080`. A hostname can be on one tunnel only and is down between the two changes, so do this once the
new copy is up (step 7 below).

**Going back.** In the new folder, `~/liminal`, stop the new copy:

```bash
docker compose down
```

In the Cloudflare dashboard, delete the hostname's route from liminal's tunnel and put it back as it was. Give the old
image its name again:

```bash
docker image tag liminal-app-old liminal-app
```

Then, in `~/liminal-old`, start the old copy. `-p liminal` is needed: the folder has a new name, and without it compose
would make a new, empty volume instead of using the old one.

```bash
docker compose -p liminal up -d
```

**When you are content** with the new copy, delete the old folder:

```bash
rm -rf ~/liminal-old
```

Delete the old database volume. This cannot be undone:

```bash
docker volume rm liminal_liminal-pgdata
```

Delete the old image:

```bash
docker image rm liminal-app-old
```

### The first start on the new database

The move to home-control starts on an empty database, in a new volume (`liminal-pgdata-home-control`). Nothing is
carried over. If an older copy runs on the box, do the steps above first, as far as the new clone.

1. Set a **new** `JWT_SECRET`, also if you have one already. User ids start again at 1.
2. Set `DB_PASSWORD` and the other settings above.
3. Add the firewall rules that let `LIMINAL_SUBNET` reach ports 8781 and 8782 on the host:
   home-control's [`docs/SETUP.md`](https://github.com/gregochr/home-control/blob/main/docs/SETUP.md), section 5.
4. Check the tunnel in the Cloudflare dashboard, before the first start: `CLOUDFLARE_TUNNEL_TOKEN` is the token of
   liminal's own tunnel, and if the public hostname is one of its routes, the service must be `http://app:8080`. If the
   hostname is still a route of another tunnel, leave it until step 7. A route to the host's address and port 8084 stops
   working, because that port is now open to the host alone. Leave Cloudflare's "Remove visitor IP headers" transform
   off: without `CF-Connecting-IP` every visitor counts as one for the login throttle.
5. Check that `docker version` shows a server of 28.0 or later: older ones let other machines on the same network
   segment reach a port published on 127.0.0.1.
6. Start it:

   ```bash
   docker compose up -d --build
   ```

7. If the public hostname is still a route of another tunnel, move it to liminal's tunnel now, as under "The tunnel"
   above.
8. Register again, then choose the rooms, favourites and lights in Settings, and set the alarms.
9. On **each** phone, turn alerts on again in Settings and send a test alert. The new database holds no subscriptions.
10. Make the checks under "Going live" in home-control's `docs/STEP-9G.md`, section 4.

The old database volume is left alone; delete it when you are content, as above.

Later updates are the `docker compose` command again.

The database is not published on the host. To look inside it:

```bash
docker compose exec db psql -U liminal -d liminal
```

The database is PostgreSQL 18, in the volume `liminal-pgdata-home-control`. A volume that an older major wrote is not
upgraded: the container stops with an error that names the data it found, and leaves it as it is. Before the first
start, `docker volume ls` should not list a volume of that name; one from a trial run can be removed with
`docker volume rm`, which deletes what is in it.

## More

- [`CLAUDE.md`](CLAUDE.md): design, API, engineering standards and known gaps
- [`AGENTS.md`](AGENTS.md): how to review this code
- [`docs/engineering/test-standards.md`](docs/engineering/test-standards.md): how tests are written here
- `docs/STEP-9G.md` in home-control: the full specification
