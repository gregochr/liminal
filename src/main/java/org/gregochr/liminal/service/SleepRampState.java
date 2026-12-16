package org.gregochr.liminal.service;

/** Where a sleep fade has got to: the current volume, the step and the total. */
public record SleepRampState(int currentVolume, int step, int totalSteps, int rampMinutes) {}
