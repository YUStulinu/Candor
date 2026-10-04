package com.candor.job;

import java.util.OptionalDouble;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BoardOrderingTest {

    private final double[] column = {0, 1024, 2048};

    @Test
    void anEmptyColumnStartsAtZero() {
        assertThat(BoardOrdering.positionAt(new double[0], 0)).hasValue(0);
    }

    @Test
    void topAndBottomExtendTheColumn() {
        assertThat(BoardOrdering.positionAt(column, 0)).hasValue(-1024);
        assertThat(BoardOrdering.positionAt(column, 3)).hasValue(3072);
        assertThat(BoardOrdering.positionAt(column, 99)).as("an index past the end means the bottom").hasValue(3072);
    }

    @Test
    void betweenTwoCardsIsTheMidpoint() {
        assertThat(BoardOrdering.positionAt(column, 1)).hasValue(512);
        assertThat(BoardOrdering.positionAt(column, 2)).hasValue(1536);
    }

    @Test
    void asksForARenumberWhenTheGapIsExhausted() {
        double a = 1;
        double b = 2;
        OptionalDouble position = OptionalDouble.of(b);
        int halvings = 0;
        // Keep inserting just below b: each insert halves the gap, as repeated drags to the same spot do.
        while (position.isPresent()) {
            b = position.getAsDouble();
            position = BoardOrdering.positionAt(new double[]{a, b}, 1);
            halvings++;
        }
        assertThat(halvings).isBetween(15, 40);
        assertThat(BoardOrdering.evenlySpaced(3)).containsExactly(0, 1024, 2048);
    }
}
