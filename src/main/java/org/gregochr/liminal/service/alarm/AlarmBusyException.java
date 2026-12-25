package org.gregochr.liminal.service.alarm;

import org.springframework.dao.QueryTimeoutException;

/** The alarm's lock was not free within the bound: whoever holds it is waiting on a database that does not answer. */
class AlarmBusyException extends QueryTimeoutException {

    AlarmBusyException() {
        super("The alarm is busy");
    }
}
