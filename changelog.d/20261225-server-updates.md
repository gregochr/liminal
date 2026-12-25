### Changed — server dependencies and images

PostgreSQL 16 to 18, with the volume mounted at `/var/lib/postgresql` as the image asks from 18 on. 19 is left out:
the JDBC driver does not yet test against it, and it has had no minor release. cloudflared 2026.12.2, the build's Node
image 26.15.1, dependency-check-maven 13.1.0 and pitest-maven 1.31.1.
