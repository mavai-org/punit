package org.mavai.punit.decl.internal.run;

import java.util.List;
import java.util.stream.IntStream;
import org.mavai.punit.decl.internal.model.ContractDeclaration;
import org.mavai.punit.decl.internal.model.InputDeclaration;

/** Keeps the sampled entry distinct while services and judges receive the author's original input. */
record InputOccurrence(int index, Object value) {
    private record Bound(int index, Object value) implements org.mavai.punit.api.ServiceContract.AssessmentEntry {
        public String inputExcerpt() {
            String text = String.valueOf(value);
            return text.codePointCount(0, text.length()) <= 256
                    ? text : text.substring(0, text.offsetByCodePoints(0, 255)) + "…";
        }

        public String toString() { return String.valueOf(value); }
    }

    static List<Object> samples(ContractDeclaration declaration) {
        List<InputDeclaration> inputs = declaration.inputs();
        if (declaration.hasBoundOperands()) {
            return IntStream.range(0, inputs.size()).mapToObj(i -> (Object) new Bound(i, inputs.get(i).value())).toList();
        }
        if (declaration.hasInputExpectations()) {
            return IntStream.range(0, inputs.size()).mapToObj(i -> (Object) new InputOccurrence(i, inputs.get(i).value())).toList();
        }
        return inputs.stream().map(InputDeclaration::value).toList();
    }

    static Object serviceValue(Object input) {
        return input instanceof Bound bound ? bound.value() : input instanceof InputOccurrence entry ? entry.value() : input;
    }

    static int ordinal(Object input) {
        return input instanceof Bound bound ? bound.index() : ((InputOccurrence) input).index();
    }

    @Override
    public String toString() {
        return String.valueOf(value);
    }
}
