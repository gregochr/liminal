package org.gregochr.liminal.service.live;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.service.engine.EngineNews;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Predicate;

/** The open event streams. Nothing here blocks: a browser that does not read is dropped. */
@Component
@Slf4j
public class LiveEvents implements EngineNews {

    private final StateAssembler assembler;
    private final ObjectMapper json;
    private final Clock clock;
    private final Executor executor;
    private final Set<Browser> browsers = ConcurrentHashMap.newKeySet();

    /**
     * Makes it.
     *
     * @param assembler what builds the picture; lazy, because the engine tells this of its changes and is read by it
     */
    public LiveEvents(@Lazy StateAssembler assembler, ObjectMapper json, Clock clock, Executor backgroundExecutor) {
        this.assembler = assembler;
        this.json = json;
        this.clock = clock;
        this.executor = backgroundExecutor;
    }

    /**
     * Takes a new stream and sends it the picture.
     *
     * @return what to run when the stream ends
     */
    public Runnable open(long userId, Sink sink) {
        Browser browser = new Browser(userId, sink, assembler, json, clock);
        browsers.add(browser);
        browser.changed();
        executor.execute(browser);
        return () -> drop(browser);
    }

    private void drop(Browser browser) {
        browsers.remove(browser);
        browser.end();
    }

    private void each(Predicate<Browser> chosen, Predicate<Browser> offer) {
        browsers.removeIf(browser -> browser.gone() && chosen.test(browser));
        browsers.stream().filter(chosen).filter(offer.negate()).toList().forEach(browser -> {
            log.warn("A browser is not reading its events and is dropped — userId={}", browser.userId());
            drop(browser);
        });
    }

    @Override
    public void changed(long userId) {
        assembler.invalidate(userId);
        moved(userId);
    }

    @Override
    public void moved(long userId) {
        each(browser -> browser.userId() == userId, Browser::changed);
    }

    /** Has every browser's picture built again, and sent if it differs from what it has. */
    public void changedAll() {
        each(browser -> true, Browser::changed);
    }

    @Override
    public void sleepFailed(long userId, String reason) {
        event(userId, "sleep:failed", Map.of("reason", reason));
    }

    @Override
    public void wakeFailed(long userId, long alarmId, String reason) {
        event(userId, "wake:failed", Map.of("alarmId", alarmId, "reason", reason));
    }

    private void event(long userId, String name, Map<String, Object> data) {
        String body = json.valueToTree(data).toString();
        each(browser -> browser.userId() == userId, browser -> browser.send(name, body));
    }

    /** Keeps the streams open through proxies that close quiet ones. */
    @Scheduled(fixedDelay = 25_000)
    public void heartbeat() {
        each(browser -> true, Browser::heartbeat);
    }

    /** Ends every stream at shutdown. */
    @EventListener(ContextClosedEvent.class)
    public void close() {
        browsers.forEach(this::drop);
    }

    int open() {
        return browsers.size();
    }
}
