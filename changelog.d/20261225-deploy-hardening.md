### Changed — the database and the app are closed to the network, and a caller cannot choose its address

The database is no longer published on the host, and its password comes from `.env` (`DB_PASSWORD`, required; the app
refuses the old public default under `prod`). The app is published on 127.0.0.1 only, so **the tunnel's route must be
`http://app:8080`**. The login throttle took the first entry of `Forwarded` or `X-Forwarded-For`, which a remote caller
writes; it now takes `CF-Connecting-IP` from the tunnel and otherwise the connection's address. There is a
`.env.example`.
