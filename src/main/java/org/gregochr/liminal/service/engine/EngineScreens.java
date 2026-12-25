package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.session.SessionKind;
import org.gregochr.liminal.session.SessionObserver;
import org.gregochr.liminal.session.SessionView;

/** Passes what the engine hears of its sessions to the screens. */
public class EngineScreens implements SessionObserver {

    private final EngineNews news;

    /** Makes it. */
    public EngineScreens(EngineNews news) {
        this.news = news;
    }

    @Override
    public void started(SessionView view) {
        news.changed(view.userId());
    }

    @Override
    public void progress(SessionView view) {
        news.changed(view.userId());
    }

    @Override
    public void failed(SessionView view, String code) {
        String reason = FailureSentences.of(code);
        if (view.id().kind() == SessionKind.SLEEP) {
            news.sleepFailed(view.userId(), reason);
        } else {
            news.wakeFailed(view.userId(), view.id().ownerId(), reason);
        }
        news.changed(view.userId());
    }

    @Override
    public void ended(SessionView view) {
        news.changed(view.userId());
    }
}
