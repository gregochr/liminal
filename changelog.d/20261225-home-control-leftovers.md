### Removed — what was left of the old Sonos, Spotify and Hue clients

The committed client libraries (`local-repo`), their Maven repository and the `Dockerfile`'s copy of them are gone, with
the entries for them in Dependabot, CodeQL, SonarCloud and the workflows' comments. `docs/` is scanned by CodeQL again.
Four finished plans in `docs/engineering` are deleted; the rules in them that still hold are now in `CLAUDE.md`,
`AGENTS.md` and `test-standards.md`. `CLAUDE.md` and `AGENTS.md` describe the app as it now is, the known gaps that the
move to home-control settles are closed with the reason, and there is a `README.md`.
The documents were checked against the code: `README.md` has the steps for the first start on the new database,
`CLAUDE.md` says what happens while the database is down, and the known gaps gained the ones the check found.
