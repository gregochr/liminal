### Fixed — an alarm that fails says so

Something unexpected going wrong as an alarm fired ended it in silence, and it could not be fired again. It now sends
"Alarm failed". A thread that cannot be started, or that fails, while a session runs or is being stopped is reported in
the same way, and leaves nothing waiting.
