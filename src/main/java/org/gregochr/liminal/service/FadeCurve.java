package org.gregochr.liminal.service;

/**
 * Controls how volume changes over time during a ramp.
 *
 * LINEAR: constant step size (2%), uniform time intervals.
 * LOGARITHMIC: exponential decay (volume = start × e^(-rate × progress)),
 *   perceived as a steady even decrease. Uses 1% steps with variable
 *   time intervals — shorter gaps early (steep curve), longer gaps late.
 */
public enum FadeCurve {

    LINEAR {
        @Override
        public int calculateVolume(int startVolume, double progress) {
            return (int) Math.round(startVolume * (1.0 - progress));
        }
    },

    LOGARITHMIC {
        private static final double DECAY_RATE = 4.0;

        @Override
        public int calculateVolume(int startVolume, double progress) {
            double scale = Math.exp(-DECAY_RATE * progress);
            return (int) Math.round(startVolume * scale);
        }
    };

    /**
     * Calculate the volume at a given progress point.
     *
     * @param startVolume the volume at the start of the ramp (0-100)
     * @param progress    0.0 (start) to 1.0 (end of ramp)
     * @return the volume level at this progress point
     */
    public abstract int calculateVolume(int startVolume, double progress);

    /**
     * Calculate the progress value (0.0-1.0) at which the curve reaches
     * a given target volume. Used to derive variable time intervals.
     */
    public double progressForVolume(int startVolume, int targetVolume) {
        if (startVolume <= 0) {
            return 1.0;
        }
        switch (this) {
            case LINEAR:
                return 1.0 - (double) targetVolume / startVolume;
            case LOGARITHMIC:
                if (targetVolume <= 0) {
                    return 1.0;
                }
                // volume = start × e^(-rate × progress)
                // progress = -ln(volume/start) / rate
                return -Math.log((double) targetVolume / startVolume) / 4.0;
            default:
                return 1.0 - (double) targetVolume / startVolume;
        }
    }
}
