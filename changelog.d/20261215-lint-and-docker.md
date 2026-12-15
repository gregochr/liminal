### CI — lint job, pinned actions and images, hardened Docker image, JDK 25 everywhere

CI gains a `Lint` job (actionlint, hadolint, yamllint with `.yamllint.yml`, ShellCheck). Third-party actions are pinned to
full commit SHAs and the Dockerfile and `docker-compose.yml` images to a version and digest (Dependabot keeps them
current, now including compose). The image runs as a non-root user and has a `HEALTHCHECK` on `/actuator/health`; the
frontend install no longer uses `--legacy-peer-deps`. The pom and CI build on Java 25, the version the image runs.
