package org.mavai.punit.decl.internal.run;

import java.util.List;
import java.util.stream.IntStream;
import org.mavai.punit.decl.internal.model.ContractDeclaration;
import org.mavai.punit.decl.internal.model.InputDeclaration;

/** Keeps the sampled entry distinct while services and judges receive the author's original input. */
record InputOccurrence(int index, Object value) {
    static List<Object> samples(ContractDeclaration declaration) {
        List<InputDeclaration> inputs = declaration.inputs();
        boolean indexed = declaration.hasInputExpectations() || declaration.hasBoundOperands();
        return IntStream.range(0, inputs.size()).mapToObj(i -> indexed
                ? new InputOccurrence(i, inputs.get(i).value()) : inputs.get(i).value()).toList();
    }

    static Object serviceValue(Object input) {
        return input instanceof InputOccurrence entry ? entry.value() : input;
    }

    static int ordinal(Object input) {
        return ((InputOccurrence) input).index();
    }

    @Override
    public String toString() {
        return String.valueOf(value);
    }
}
