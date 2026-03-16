package org.gregochr.liminal.service;

public record SleepRampState(int currentVolume, int step, int totalSteps, int rampMinutes) {}
