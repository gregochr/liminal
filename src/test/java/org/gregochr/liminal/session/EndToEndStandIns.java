package org.gregochr.liminal.session;

import org.gregochr.liminal.service.live.LiveEvents;
import org.gregochr.liminal.service.push.NotificationService;
import org.mockito.Mockito;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.time.Clock;
import java.util.function.BooleanSupplier;

/** What the end-to-end app is given in place of, or around, its own beans. */
final class EndToEndStandIns {

    private EndToEndStandIns() {
    }

    /** The virtual clock and ports, a data source that can be taken down, and a notification service to ask. */
    static void register(GenericApplicationContext beans, Clock clock, SessionPorts ports,
            BooleanSupplier databaseDown) {
        beans.registerBean("virtualClock", Clock.class, () -> clock, bean -> bean.setPrimary(true));
        beans.registerBean("virtualPorts", SessionPorts.class, () -> ports, bean -> bean.setPrimary(true));
        beans.registerBean("breakableDatabase", BeanPostProcessor.class, () -> breakable(databaseDown));
        beans.registerBean("spiedPushes", SpyPushes.class, SpyPushes::new);
        beans.registerBean("realTimeStreams", BeanPostProcessor.class, EndToEndStandIns::timedForReal);
    }

    /**
     * Has the event streams time their sends by the real clock. A browser that takes twenty seconds over one is given
     * up, and these sends are real ones: by the virtual clock, which leaps minutes at a time, one that is merely on
     * its way looks stuck and the test's stream is dropped.
     */
    private static BeanPostProcessor timedForReal() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String name) {
                if (bean instanceof LiveEvents) {
                    ReflectionTestUtils.setField(bean, "clock", Clock.systemUTC());
                }
                return bean;
            }
        };
    }

    /** Wraps the notification service in a spy, so that what is pushed can be asked for. */
    private static final class SpyPushes implements BeanPostProcessor {
        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            return bean instanceof NotificationService ? Mockito.spy(bean) : bean;
        }
    }

    /** A data source that gives no connection while the database is said to be down. */
    private static BeanPostProcessor breakable(BooleanSupplier databaseDown) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                if (!(bean instanceof DataSource source)) {
                    return bean;
                }
                return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {DataSource.class},
                    (proxy, method, arguments) -> {
                        if (databaseDown.getAsBoolean() && "getConnection".equals(method.getName())) {
                            throw new SQLException("The database is down");
                        }
                        try {
                            return method.invoke(source, arguments);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
            }
        };
    }
}
