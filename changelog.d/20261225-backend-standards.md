### Tests — the backend meets home-control's gates

Every class must now have 95% of its lines and 90% of its branches covered; only the application's main class is left
out. Checkstyle's size and complexity limits are all on, the class fan-out limit of 25 included. PIT
covers `service`, `controller` and `config` at 85% with the stronger mutators.

Three bugs came out of it. An alarm whose start failed with an error, rather than an exception, was not told to anybody
and was not cleaned up after. Registration with a missing or too long field answered 503 or an internal message; it now
says what is wrong with each field, and a sign-in with a field missing answers like any other wrong sign-in. The H2
console's path is refused under the prod profile instead of being let through to a console that is switched off.

Creating and changing an alarm now read the request into `AlarmRequest`, which holds only what a person may choose,
instead of into the stored entity. Requests are answered as before.
