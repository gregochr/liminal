package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.session.SessionId;
import org.gregochr.liminal.session.SessionKind;
import org.gregochr.liminal.session.SessionView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

@ExtendWith(MockitoExtension.class)
class EngineScreensTest {

    @Mock private EngineNews news;
    @InjectMocks private EngineScreens screens;

    private static SessionView view(SessionKind kind) {
        return new SessionView(new SessionId(kind, 7, 1), 3, null, null, null, 0);
    }

    @Test
    void everyTurnOfASessionIsAChangeForItsOwner() {
        screens.started(view(SessionKind.WAKE));
        screens.progress(view(SessionKind.WAKE));
        screens.ended(view(SessionKind.WAKE));

        verify(news, times(2)).changed(3);
        // A step of the volume changes nothing stored.
        verify(news).moved(3);
        verifyNoMoreInteractions(news);
    }

    @Test
    void aFailureIsToldAsASleepsOrAsItsAlarms() {
        screens.failed(view(SessionKind.SLEEP), "no room is online");
        screens.failed(view(SessionKind.WAKE), "liminal could not play your wake-up music.");

        verify(news).sleepFailed(3, "No speaker is online.");
        verify(news).wakeFailed(3, 7, "liminal could not play your wake-up music.");
        verify(news, times(2)).changed(3);
        verifyNoMoreInteractions(news);
    }
}
