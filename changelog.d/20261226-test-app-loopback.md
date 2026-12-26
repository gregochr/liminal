### Tests — the restarted app can no longer be answered for by another program

A restart test failed once on a Mac with a 404: the app under test listened on every address, macOS gave it a port that another program already held on 127.0.0.1, and that program answered the test. The test profile now listens on 127.0.0.1 only, the address the tests call. Production is unchanged.
