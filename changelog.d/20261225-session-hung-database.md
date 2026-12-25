### Fixed — a database that hangs does not silence an alarm

The session engine waits five seconds for a read it needs before a wake starts, or to take sessions up at start-up, and
then treats it as failed: the alarm's deadline still holds and you are still told. A sleep whose first save hangs is
given up at its deadline. In production the database connection now has a connect and a socket timeout.
