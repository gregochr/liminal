### Tests — ArchUnit layering rules and dependency analysis, with the findings fixed

`ArchitectureTest` enforces controller → service → repository → model layering, no package cycles and no standard
streams, and `maven-dependency-plugin:analyze-only` fails `verify` on undeclared, unused or wrongly scoped dependencies.
Findings fixed: the `config` ↔ `service` cycle (the typed properties classes moved to a new `properties` package),
`ChaosController` reaching into a repository (now through `PlaybackConfigService.findConfig`), 29 used-but-undeclared
dependencies (now declared), two test-only Resilience4j artifacts (now test-scoped), and the unused
`spring-security-test` and Testcontainers dependencies (removed).
