### Sessions — the engine split, with no change in behaviour

Taking up what was saved moved out of `SessionEngine` into `TakingUp`, and the retry of that read into `SavedSessions`,
so that the engine stays within the class fan-out limit. Everything that ran under the engine's lock still does: the new
class has none of its own. More tests hold what mutation testing showed nothing held.
