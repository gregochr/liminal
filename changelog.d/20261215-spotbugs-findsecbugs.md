### CI — SpotBugs with FindSecBugs fails the build

SpotBugs 4.10 with FindSecBugs 1.14 runs in `verify` at effort Max and threshold High with `failOnError`, the settings
home-control uses, with an empty exclude file at `build-config/spotbugs-exclude.xml`. The first run found one issue,
the disabled CSRF protection in `SecurityConfig` (see the pull request for the decision it needs).
