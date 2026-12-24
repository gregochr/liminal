package org.gregochr.liminal.homecontrol;

import java.io.IOException;
import java.io.Reader;

/**
 * Reads the lines of an event stream without ever holding more than a limit, so a stream with no line ends cannot
 * exhaust the heap. A line ends at {@code \r}, {@code \n} or both together.
 */
final class BoundedLines {

    /** A line longer than the limit. */
    static final class TooLong extends IOException {

        private static final long serialVersionUID = 1L;

        TooLong() {
            super("A line of the event stream is too long");
        }
    }

    private final Reader reader;
    private final int limit;
    private boolean afterReturn;

    BoundedLines(Reader reader, int limit) {
        this.reader = reader;
        this.limit = limit;
    }

    /**
     * The next line, without its end.
     *
     * @return the line, or null at the end of the stream; a last line with no end is dropped, as its event never ended
     * @throws IOException if the stream fails
     * @throws TooLong if the line is longer than the limit
     */
    String next() throws IOException {
        StringBuilder line = new StringBuilder();
        int read = reader.read();
        if (afterReturn && read == '\n') {
            read = reader.read();
        }
        while (read >= 0 && read != '\n' && read != '\r') {
            if (line.length() == limit) {
                throw new TooLong();
            }
            line.append((char) read);
            read = reader.read();
        }
        afterReturn = read == '\r';
        return read < 0 ? null : line.toString();
    }
}
