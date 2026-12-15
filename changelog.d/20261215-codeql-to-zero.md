### Security — CodeQL gate is zero; the log-injection and message-exposure findings are fixed

Every request-derived value in a log line now goes through `LogSafe` (`AlarmService`, `PlaybackConfigService`,
`SchedulerService`, `UserService`, `SonosCallbackController`, `SseAsyncErrorHandler`, and the dev mock server), the
Spotify OAuth callback no longer returns the exception message to the browser, and the in-memory dev database no longer
has an empty password. `.github/codeql-baseline.json` is deleted: the CodeQL job now fails on any error-severity or
high-severity finding that is not in the reviewed accepted list.
