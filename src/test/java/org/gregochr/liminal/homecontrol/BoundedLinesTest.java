package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.StringReader;

import org.junit.jupiter.api.Test;

/** The lines of an event stream, held only up to a limit. */
class BoundedLinesTest {

    private static BoundedLines lines(String text) {
        return new BoundedLines(new StringReader(text), 4);
    }

    @Test
    void aLineEndsAtAReturnANewlineOrBoth() throws IOException {
        BoundedLines lines = lines("a\nbb\r\nc\rd\r\r\n\n");

        for (String expected : new String[] {"a", "bb", "c", "d", "", ""}) {
            assertThat(lines.next()).isEqualTo(expected);
        }
        assertThat(lines.next()).isNull();
    }

    @Test
    void aNulCharacterIsPartOfALineNotItsEnd() throws IOException {
        assertThat(lines("a\0b\n").next()).isEqualTo("a\0b");
    }

    @Test
    void aLastLineWithNoEndIsDropped() throws IOException {
        BoundedLines lines = lines("a\nbb");

        assertThat(lines.next()).isEqualTo("a");
        assertThat(lines.next()).isNull();
    }

    @Test
    void aLineMayBeAsLongAsTheLimitAndNoLonger() throws IOException {
        assertThat(lines("abcd\n").next()).isEqualTo("abcd");
        BoundedLines tooLong = lines("abcde\n");
        assertThatThrownBy(tooLong::next).isInstanceOf(BoundedLines.TooLong.class);
    }
}
