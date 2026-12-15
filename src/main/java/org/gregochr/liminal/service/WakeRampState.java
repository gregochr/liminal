package org.gregochr.liminal.service;

/** Where a wake ramp has got to: the volume now and at the end, and the step out of the total. */
public record WakeRampState(long alarmId, long userId, int currentVolume, int targetVolume, int step,
                            int totalSteps, int rampMinutes) {}
