### Tests — updates that only say what a service does not know change nothing

home-control's services now send a state again when only `reported.unknown` has changed. Tests pin that liminal does
nothing about one, on the wire, in the catalogue listener and in a sleep or wake under way, and that an event line too
long to hold ends the stream without being asked for again.
