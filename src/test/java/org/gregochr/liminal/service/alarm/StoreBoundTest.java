package org.gregochr.liminal.service.alarm;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the bound does with what the work throws. */
class StoreBoundTest {

    @Test
    void anErrorThrownByTheWorkComesBackAsAFailureThatCarriesIt() {
        Error broken = new LinkageError("broken");

        assertThatThrownBy(() -> TestBounds.generous().get(() -> {
            throw broken;
        })).isInstanceOf(IllegalStateException.class).hasCause(broken);
    }

    @Test
    void anExceptionThrownByTheWorkComesBackAsItWas() {
        RuntimeException failure = new UnsupportedOperationException("no");

        assertThatThrownBy(() -> TestBounds.generous().get(() -> {
            throw failure;
        })).isSameAs(failure);
    }
}
