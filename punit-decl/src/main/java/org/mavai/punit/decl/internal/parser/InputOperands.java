package org.mavai.punit.decl.internal.parser;

import static org.mavai.punit.decl.internal.parser.Yaml.fail;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.mavai.punit.decl.ContractConfigurationException;
import org.mavai.punit.decl.internal.model.FormDeclaration;
import org.mavai.punit.decl.internal.model.InputDeclaration;
import org.mavai.punit.decl.internal.model.PostconditionForm;

/** Type-checks each bound operand with the parser for the corresponding literal. */
record InputOperands(List<InputDeclaration> inputs, Map<String, String> views, Path directory, Roots roots) {
    FormDeclaration parse(Map<String, Object> entry, String where) {
        for (var field : entry.entrySet()) {
            if (field.getValue() instanceof Map<?, ?> ref && ref.containsKey("from-input")) {
                String key = field.getKey();
                PostconditionForm operator = FormParser.forKey(key);
                boolean comparison = operator != null && operator.acceptsBoundOperand();
                if (!(comparison || key.equals("rubric")) || !ref.keySet().equals(Set.of("from-input"))
                        || !(ref.get("from-input") instanceof String name) || name.isEmpty()) {
                    throw fail(where + ": invalid input binding shape for " + key);
                }
                if (key.equals("rubric") && !entry.containsKey("judge")) {
                    throw fail(where + ": invalid input binding shape: rubric requires judge");
                }
                List<FormDeclaration> resolved = new ArrayList<>();
                for (int index = 0; index < inputs.size(); index++) {
                    String location = where + ", inputs[" + index + "], " + key + " from-input " + name;
                    Map<String, Object> values = inputs.get(index).values();
                    if (!values.containsKey(name)) {
                        throw fail(location + ": missing input binding");
                    }
                    Map<String, Object> literal = new LinkedHashMap<>(entry);
                    literal.put(key, values.get(name));
                    try {
                        FormDeclaration form = key.equals("rubric")
                                ? FormParser.parseExpected(literal, location, views,
                                    value -> InputsParser.rubricText(value, location, directory, roots))
                                : FormParser.parse(literal, location, views);
                        resolved.add(form);
                    } catch (ContractConfigurationException error) {
                        throw fail(location + ": invalid input binding: " + error.getMessage(), error);
                    }
                }
                FormDeclaration first = resolved.getFirst();
                return new FormDeclaration(first.form(), first.form().judged() ? first.argument() : name,
                        first.view(), first.path(), first.optional(), null, name, List.copyOf(resolved));
            }
        }
        return FormParser.parse(entry, where, views);
    }
}
