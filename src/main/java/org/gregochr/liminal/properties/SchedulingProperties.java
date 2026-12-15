package org.gregochr.liminal.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.ZoneId;

/**
 * Where alarm times are interpreted.
 *
 * <p>An alarm's {@code wakeTime} is a wall-clock time ("07:00"), not an instant, so it only
 * means something relative to a zone. Quartz and {@code ZoneId.systemDefault()} both fall
 * back to the JVM's default zone, and a container's default is UTC unless someone sets
 * {@code TZ} — which meant a 07:00 alarm fired at 08:00 local during British Summer Time, with
 * nothing logged because the JVM saw it fire exactly on time.
 *
 * <p>This makes the zone explicit configuration rather than an inherited environment default,
 * so changing the deployment cannot silently move every alarm in the system. Set with
 * {@code liminal.timezone} (env {@code LIMINAL_TIMEZONE}); an unknown zone id fails startup
 * rather than falling back to anything.
 */
@Component
@ConfigurationProperties(prefix = "liminal")
@Getter
@Setter
public class SchedulingProperties {

    /** IANA zone id in which alarm wall-clock times are interpreted. */
    private ZoneId timezone = ZoneId.of("Europe/London");
}
