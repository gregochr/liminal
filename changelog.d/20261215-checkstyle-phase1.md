### CI — Checkstyle with home-control's style rules fails the build

`maven-checkstyle-plugin` 3.6.0 (Checkstyle 14.5.0) runs in `validate` with home-control's rules, in `build-config/`:
the Javadoc mandate on public types and methods in `src/main` (tests are exempt through the same suppressions file),
Indentation (4 spaces, wrapped lines at least 4 further in, so liminal's 8-space continuation stays valid), no star
imports or unused imports, braces on every block, 120-column lines and the naming and whitespace checks. The size and
complexity limits (`FileLength`, `MethodLength`, `CyclomaticComplexity`, `NPathComplexity`, `ClassFanOutComplexity`,
`ParameterNumber`) come in a later change. The 403 existing violations are fixed: star imports expanded, braces added,
long lines wrapped, a few names changed and Javadoc written for the 235 public types and methods that had none. No
behaviour changes.
