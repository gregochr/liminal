package org.gregochr.liminal.model;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * What must never appear in a response, and what must never be settable from a request.
 *
 * <p>These entities are the wire format — the root cause behind several defects already
 * fixed — so "is this field exposed?" is decided by Jackson annotations rather than by a DTO
 * layer. That makes it worth asserting directly: a serialisation change is a one-word edit
 * with no compile error and no visible test failure anywhere else.
 */
class WireFormatSecurityTest {

    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        // Jackson 3 (tools.jackson) bundles java.time natively — no module to register. Note
        // the package: com.fasterxml.jackson is the Jackson 2 line and is also on the
        // classpath, and importing that one fails on LocalTime.
        //
        // FAIL_ON_NULL_FOR_PRIMITIVES off to match Spring Boot's auto-configured mapper.
        // A bare ObjectMapper rejects a PlaybackConfig body that omits its primitive
        // booleans — reproduced against main's unmodified entity, so it is pre-existing and
        // not something these changes introduced.
        mapper = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .build();
    }

    @Test
    void anAlarmResponseCarriesNeitherTheOwnerNorTheirPasswordHash() throws Exception {
        User owner = User.builder()
                .id(42L).username("alice").displayName("Alice")
                .passwordHash("$2a$10$notARealHashButShouldNeverLeak")
                .role(Role.USER)
                .build();
        Alarm alarm = Alarm.builder()
                .id(7L).user(owner)
                .alarmType(AlarmType.RECURRING)
                .days(List.of(DayOfWeek.MONDAY))
                .wakeTime(LocalTime.of(7, 30))
                .startVolume(10).targetVolume(60).rampDurationMinutes(20)
                .enabled(true)
                .build();

        String json = mapper.writeValueAsString(alarm);

        assertThat(json).doesNotContain("$2a$10$notARealHashButShouldNeverLeak");
        assertThat(json).doesNotContain("passwordHash");
        assertThat(json).doesNotContain("\"user\"");
        // The alarm's own data must still be there — this is not just an empty object.
        assertThat(json).contains("\"wakeTime\"").contains("\"MONDAY\"").contains("\"targetVolume\":60");
    }

    @Test
    void anAlarmRequestCannotSetAnOwner() throws Exception {
        // Reinforces the ownership fix structurally: the body has no way to express an owner,
        // so a caller cannot create an alarm on someone else's speakers even if the service
        // layer later stopped overwriting it.
        Alarm alarm = mapper.readValue("""
                {"alarmType":"RECURRING","days":["MONDAY"],"wakeTime":"07:30",
                 "startVolume":10,"targetVolume":60,"rampDurationMinutes":20,"enabled":true,
                 "user":{"id":9999,"username":"victim"}}
                """, Alarm.class);

        assertThat(alarm.getUser()).isNull();
    }

    @Test
    void aUserResponseNeverCarriesThePasswordHash() throws Exception {
        String json = mapper.writeValueAsString(User.builder()
                .id(42L).username("alice").displayName("Alice")
                .passwordHash("$2a$10$secret").role(Role.USER).build());

        assertThat(json).doesNotContain("passwordHash").doesNotContain("$2a$10$secret");
        assertThat(json).contains("\"username\":\"alice\"");
    }

    @Test
    void aUserRequestCannotSetAPasswordHashDirectly() throws Exception {
        // Registration takes a raw password and hashes it in UserService. Accepting a hash
        // from a body would let a caller install a known one.
        User user = mapper.readValue(
                "{\"username\":\"alice\",\"passwordHash\":\"$2a$10$attackerChosen\"}", User.class);

        assertThat(user.getPasswordHash()).isNull();
    }

    @Test
    void theHueAppKeyIsAcceptedButNeverReturned() throws Exception {
        // WRITE_ONLY rather than JsonIgnore: the Settings screen must still be able to set
        // it. The two OAuth refresh tokens beside it were already hidden; this one was not.
        PlaybackConfig written = mapper.readValue(
                "{\"hueBridgeIp\":\"192.168.1.50\",\"hueAppKey\":\"super-secret-key\"}",
                PlaybackConfig.class);
        assertThat(written.getHueAppKey())
                .as("must still be settable, or Hue can never be configured")
                .isEqualTo("super-secret-key");

        String json = mapper.writeValueAsString(written);

        assertThat(json).doesNotContain("super-secret-key");
        assertThat(json).doesNotContain("sonosRefreshToken").doesNotContain("spotifyRefreshToken");
        // ...but the UI still needs to know whether one is stored, to decide if Save may
        // proceed without the user retyping it.
        assertThat(json).contains("\"hueAppKeyConfigured\":true");
    }

    @Test
    void hueAppKeyConfiguredIsFalseWhenNoKeyIsStored() throws Exception {
        String json = mapper.writeValueAsString(
                PlaybackConfig.builder().hueBridgeIp("192.168.1.50").build());

        assertThat(json).contains("\"hueAppKeyConfigured\":false");
    }
}
