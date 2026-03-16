package org.gregochr.liminal.service;

public record WakeRampState(long alarmId, long userId, int currentVolume, int targetVolume, int step, int totalSteps, int rampMinutes) {}
