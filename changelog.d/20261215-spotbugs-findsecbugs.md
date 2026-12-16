### CI — SpotBugs with FindSecBugs fails the build

SpotBugs 4.10 with FindSecBugs 1.14 runs in `verify` at effort Max and threshold High with `failOnError`, the settings
home-control uses, with an empty exclude file at `build-config/spotbugs-exclude.xml`. The first run found one issue,
the disabled CSRF protection in `SecurityConfig`, now excluded with the owner's approval (2026-12-15). The exclusion's
premise, a stateless API with no cookie or session, is enforced by the new `StatelessAuthIT`.
