package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.RampMember;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;

/** Runs a session's parts, each on its own thread, so that the lights and each speaker never wait for one another. */
final class Parts {

    private static final Logger LOG = LoggerFactory.getLogger(Parts.class);

    private static final String MUSIC = "music";

    private final Calls calls;

    Parts(SessionPorts ports) {
        this.calls = new Calls(ports);
    }

    Calls calls() {
        return calls;
    }

    /**
     * Starts everything the plan asks for. Every part is enlisted before the first one runs, so that a quick one
     * cannot make the session look started, or ended, while another has yet to begin.
     */
    void start(Session session, Instant deadline) {
        SessionPlan plan = session.plan();
        ready(session);
        Map<String, Runnable> bodies = new LinkedHashMap<>();
        for (HueGroup group : plan.hueGroups()) {
            bodies.put(group.path(), () -> new Lights(session, calls, group).run(deadline));
        }
        if (!plan.rooms().isEmpty()) {
            bodies.put(MUSIC, () -> {
                if (plan instanceof SleepPlan sleep) {
                    new SleepMusic(session, calls, sleep).run();
                } else {
                    new WakeMusic(session, calls, (WakePlan) plan).run(deadline);
                }
            });
        }
        bodies.keySet().forEach(name -> session.enlist());
        bodies.forEach((name, body) -> run(session, name, body));
    }

    /** Follows a fade found already running. */
    void takeUp(Session session, ServiceKind service, String resource, RampMember member, String epoch) {
        ready(session);
        RampRunner runner;
        if (service == ServiceKind.SONOS) {
            runner = session.plan() instanceof SleepPlan sleep
                ? new SleepMusic(session, calls, sleep).fade()
                : new WakeMusic(session, calls, (WakePlan) session.plan()).fade();
        } else {
            HueGroup group = HueGroup.parse(resource);
            lights(session, group);
            runner = new Lights(session, calls, group).fade();
        }
        session.enlist();
        run(session, service == ServiceKind.SONOS ? MUSIC : resource, () -> {
            session.partStarted(true);
            runner.takeUp(member, epoch);
        });
    }

    /** Makes a session ready to be stopped, for everything its plan names, before any part of it has run. */
    private void ready(Session session) {
        if (!session.plan().rooms().isEmpty()) {
            session.target(MUSIC, StopCalls.pause(session, calls.ports()));
        }
        session.plan().hueGroups().forEach(group -> lights(session, group));
    }

    private void lights(Session session, HueGroup group) {
        session.target(group.path(), StopCalls.lights(session, calls.ports(), group));
    }

    /** Sends a stop's calls, each target on its own thread, so that none waits for another. */
    void stop(Session session) {
        for (StopCalls.Target target : session.targets()) {
            spawn(session, "stop", new StopCalls(session, calls, target));
        }
    }

    private void run(Session session, String resource, Runnable body) {
        spawn(session, resource, () -> {
            Object finished = Contained.call(Executors.callable(body, Boolean.TRUE), LOG, "A session's part failed");
            if (finished == null) {
                session.alert("Something went wrong", "liminal failed while running your session.");
            }
            // Whoever made the last call sends the stop calls again, in case it landed after the stop's own.
            if (session.toBeStopped()) {
                new StopCalls(session, calls, session.target(resource)).run();
            }
            session.partEnded(calls.now());
        });
    }

    private void spawn(Session session, String name, Runnable work) {
        calls.ports().spawner().spawn(session.id().musicKey() + " " + name, work);
    }
}
