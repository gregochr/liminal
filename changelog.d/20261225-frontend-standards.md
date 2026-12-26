### Changed — the web app meets the project's bar

Coverage floors are now 95% statements and functions as well as 95% lines and 90% branches, for every file, and
new files are measured wherever they are put. Unused code, styles and files are gone, and the frontend README
describes this app.

Controls have names a screen reader can read: the main navigation and current page, the health check's result,
and each alarm's edit button and switch by time and days. Quiet notices are announced, the loading spinner has
words, and the keyboard keeps its place when a speaker room is moved up or removed.

Fixed: a late 401 for an old token signed out a newer sign-in, or said "Signed out" when nobody was. A page
that was not the app's, such as a proxy's sign-in, counted as success: saving settings could put it in their
place. A refused sign-in or registration did not show the
server's sentence. Anything but a token answered at sign-in was stored as one. Spring's default error text was
shown as if written for a person, and server sentences had a status code added. A failed Start sleep, alarm
change or settings save could claim nothing had happened when that was not known; an alarm change in doubt now
reads the list again. Stop everything says the stop was sent, not that it is stopping.

Development tools are up to date: jsdom 31.3.0, Vite 8.4.4, @types/react 19.3.4, and the fixes `npm audit`
offered without breaking changes.

What the app writes to the browser's console about a failure is kept to one line, so that text from the server
cannot pass for a log line of its own.
