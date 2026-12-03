package org.mavai.punit.api.judge;

/**
 * Whether a judge's instructions read a rubric. A criterion is checked
 * against it when built: a judge that requires a rubric is refused
 * without one, and a judge that reads none is refused with one.
 */
public enum RubricUse {

    /** The judge compares the response with a rubric and needs one. */
    REQUIRED,

    /** The judge's instructions read no rubric. */
    NONE,

    /** The judge does not say; a criterion may give it a rubric or not. */
    UNSTATED
}
