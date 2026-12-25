package org.gregochr.liminal.service.live;

import java.io.IOException;

/** One browser's end of the event stream. Sending may block for as long as the browser does not read. */
public interface Sink {

    /** Sends an event with a JSON body. */
    void event(String name, String json) throws IOException;

    /** Sends a comment that keeps the connection open. */
    void heartbeat() throws IOException;

    /** Ends the stream. */
    void close();
}
