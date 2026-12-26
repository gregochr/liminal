### Fixed — empty days, times finer than a minute, and fades the service describes only in part

A null among an alarm's days is answered 400 with a sentence instead of 500. A wake time with seconds or fractions is
refused rather than cut to the minute without saying so. A ramp field that cannot be read no longer stops a session or
sets off a false "did not start" alert: a fade with no end is taken from its start and length, or checked with the
service; one with no key or command id is still followed by the other; one with no length, start or target is not kept
or posted again.
