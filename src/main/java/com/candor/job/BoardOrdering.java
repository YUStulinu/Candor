package com.candor.job;

import java.util.OptionalDouble;

/**
 * Card order within a column, as fractional positions: a card dropped between
 * two others gets the midpoint of their positions, so a move writes one row,
 * not the whole column. Halving the gap again and again eventually runs out
 * of floating-point room; when it gets too small, the column is renumbered
 * with even gaps (rare, and still one transaction).
 */
final class BoardOrdering {

    static final double GAP = 1024;
    static final double MIN_GAP = 1e-6;

    private BoardOrdering() {
    }

    /**
     * Position for a card inserted at {@code index} into a column whose other
     * cards have the given (ascending) positions. Empty when the neighbours are
     * too close together and the column must be renumbered first.
     */
    static OptionalDouble positionAt(double[] sorted, int index) {
        if (sorted.length == 0) {
            return OptionalDouble.of(0);
        }
        if (index <= 0) {
            return OptionalDouble.of(sorted[0] - GAP);
        }
        if (index >= sorted.length) {
            return OptionalDouble.of(sorted[sorted.length - 1] + GAP);
        }
        double before = sorted[index - 1];
        double after = sorted[index];
        if (after - before < MIN_GAP) {
            return OptionalDouble.empty();
        }
        return OptionalDouble.of(before + (after - before) / 2);
    }

    /** Even positions 0, GAP, 2·GAP... for a column of {@code size} cards. */
    static double[] evenlySpaced(int size) {
        double[] positions = new double[size];
        for (int i = 0; i < size; i++) {
            positions[i] = i * GAP;
        }
        return positions;
    }
}
