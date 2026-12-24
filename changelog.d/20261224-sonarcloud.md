### CI — SonarCloud scan with coverage and the quality gate

CI now scans the repository in SonarCloud (`gregochr_liminal`): Java main and test code, the frontend and the build
files, with the backend's JaCoCo report and the frontend's `lcov.info`. A failed quality gate fails the run. The
frontend's `lcov.info` paths now start at the repository root. Every PR must show zero open SonarCloud issues.
Every `npm ci`, in the workflows and the Dockerfile, now runs with `--ignore-scripts`.
A follower test helper now reads its test hook before it announces the line, so a hook set for the next event no
longer runs on the one before (a failure seen in CI).
