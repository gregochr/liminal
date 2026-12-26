package org.gregochr.liminal;

import java.util.List;

/** The scheduling store on H2. */
class SchedulingRestartIT extends SchedulingBreakageContract {

    @Override
    List<String> database(String name) {
        return List.of("--spring.datasource.url=jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
    }

    @Override
    String refuseNewRows(String table) {
        return "ALTER TABLE " + table + " ADD CONSTRAINT no_new CHECK (1 = 0) NOCHECK";
    }
}
