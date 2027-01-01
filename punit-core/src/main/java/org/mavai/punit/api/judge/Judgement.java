package org.mavai.punit.api.judge;

import java.util.Objects;
import java.util.Optional;

/**
 * A judge's answer for one response: a pass, a fail, or a statement
 * that it cannot judge. A judge gives one verdict and never a score.
 *
 * <p>A fail and a cannot-judge explain themselves; a pass may.
 */
public sealed interface Judgement {

    /** The response has the property the judge was asked about. */
    static Judgement pass() {
        return new Pass(null);
    }

    /** A pass, with the judge's explanation. */
    static Judgement pass(String explanation) {
        Objects.requireNonNull(explanation, "explanation");
        return new Pass(explanation);
    }

    /** The response does not have the property; the explanation says why. */
    static Judgement fail(String explanation) {
        return new Fail(explanation);
    }

    /**
     * The judge cannot decide, for the reason given. The trial is left
     * undecided and is never counted against the service.
     */
    static Judgement cannotJudge(String explanation) {
        return new CannotJudge(explanation);
    }

    /** A categorical result from a decision judge. Only a selected label has a probability. */
    record Choice(String cause, String label, java.math.BigDecimal probability) {
        public Choice {
            if ("selected".equals(cause)) {
                if (label == null || !java.util.Set.of("pass", "fail", "cannot-judge").contains(label)
                        || probability == null || probability.signum() < 0
                        || probability.compareTo(java.math.BigDecimal.ONE) > 0) {
                    throw new IllegalArgumentException("invalid selected choice");
                }
            } else if (!("tie".equals(cause) || "abstained".equals(cause))
                    || label != null || probability != null) {
                throw new IllegalArgumentException("invalid undecided choice");
            }
        }
    }

    /** A pass. Made by {@link Judgement#pass()} and {@link Judgement#pass(String)}. */
    final class Pass implements Judgement {

        private final String explanation;

        private Pass(String explanation) {
            this.explanation = explanation;
        }

        /** The judge's explanation; empty when it gave none. */
        public Optional<String> explanation() {
            return Optional.ofNullable(explanation);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Pass that && Objects.equals(explanation, that.explanation);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(explanation);
        }

        @Override
        public String toString() {
            return explanation == null ? "Pass" : "Pass[explanation=" + explanation + "]";
        }
    }

    /**
     * A fail.
     *
     * @param explanation why the response fails
     */
    record Fail(String explanation) implements Judgement {
        public Fail {
            Objects.requireNonNull(explanation, "explanation");
        }
    }

    /**
     * A statement that the judge cannot decide.
     *
     * @param explanation why it cannot
     */
    record CannotJudge(String explanation) implements Judgement {
        public CannotJudge {
            Objects.requireNonNull(explanation, "explanation");
        }
    }
}
