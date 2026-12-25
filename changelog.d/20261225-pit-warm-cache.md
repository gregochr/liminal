### CI — one job warms the Maven cache for the PIT jobs

The ten mutation jobs each downloaded Maven's files at once, and Maven Central answered HTTP 429. A `Maven
dependencies (warm cache)` job now downloads what they need and saves it, and they only restore it. They still run, and
download for themselves, if that job fails. The session engine's parts of the mutation run are sized to finish well
inside the time limit.
