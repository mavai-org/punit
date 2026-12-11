package org.mavai.punit.lm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.mavai.punit.decl.spi.ConfiguredService;
import org.mavai.punit.decl.spi.ServiceType;
import org.mavai.punit.lm.JudgeMaterial.StockInstruction;
import org.mavai.punit.lm.providers.LmProvider;
import org.mavai.punit.lm.providers.Providers;

/**
 * The built-in {@code language-model-judge} service type.
 *
 * <p>A judge is a language model used as an instrument: a contract's
 * {@code judge:} form names it, and it decides, per trial, whether a
 * response passes. As a service type it is a curried
 * {@code language-model}: every language-model key under the same name
 * and with the same meaning, except {@code response-schema}, which the
 * type fixes — every judge answers in {@code mavai-judgement/1},
 * imposed through the declared provider's own structured-output field.
 * Declaring the service is declaring the schema, so no
 * {@code capabilities:} line is asked for beside it.
 *
 * <p>Its {@code system-prompt} states the question the judge answers:
 * inline, as {@code {file: <path>}}, or as a stock instruction shipped
 * with the framework, {@code {stock: judge/<name>@<version>}}.
 *
 * <p>Its optional {@code request-template} is the judge's own user
 * message, sent in place of the default layout
 * ({@link JudgeRequestTemplate}).
 */
public final class LanguageModelJudgeServiceType implements ServiceType {

    static final String NAME = "language-model-judge";

    /** Public no-argument constructor for {@link java.util.ServiceLoader}. */
    public LanguageModelJudgeServiceType() {}

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> fileValueKeys() {
        return List.of("system-prompt", JudgeRequestTemplate.KEY);
    }

    @Override
    public ConfiguredService configure(String serviceName, Map<String, Object> configuration) {
        Declared declared = declared(serviceName, configuration);
        LanguageModelServiceType.refuseUnhonoured(serviceName, declared.parameters());
        return new LanguageModelJudge(serviceName, declared.parameters(), declared.stock(),
                declared.template());
    }

    @Override
    public ExplorePoint explorePoint(String serviceName, Map<String, Object> configuration) {
        Declared declared = declared(serviceName, configuration);
        List<String> notes = new ArrayList<>();
        LanguageModelParameters parameters =
                LanguageModelServiceType.degraded(serviceName, declared.parameters(), notes);
        return new ExplorePoint(new LanguageModelJudge(serviceName, parameters, declared.stock(),
                declared.template()),
                notes.isEmpty() ? null : String.join("; ", notes));
    }

    /**
     * A judge's validated configuration: the language-model parameters
     * with the system prompt resolved to text and the response schema
     * fixed, the stock instruction the prompt came from, if any, and
     * the judge's own request template, if it declares one.
     */
    private record Declared(LanguageModelParameters parameters, StockInstruction stock,
            JudgeRequestTemplate template) {}

    private static Declared declared(String serviceName, Map<String, Object> configuration) {
        if (configuration.containsKey("response-schema")) {
            throw ParameterValidation.fail(serviceName, "`response-schema:` is not a key of a `"
                    + NAME + "` service — the type fixes the answer, and every judge gives a "
                    + "judgement (" + JudgeMaterial.JUDGEMENT_SCHEMA_VERSION + ")");
        }
        Object prompt = configuration.get("system-prompt");
        StockInstruction stock = null;
        if (prompt instanceof Map<?, ?> form) {
            stock = stockInstruction(serviceName, form);
            configuration = new LinkedHashMap<>(configuration);
            configuration.put("system-prompt", stock.text());
        } else if (!(prompt instanceof String text) || text.isEmpty()) {
            throw ParameterValidation.fail(serviceName, "`system-prompt:` is required in the "
                    + "configuration — it states the question the judge answers, inline, as "
                    + "`{file: <path>}`, or as a stock instruction "
                    + "`{stock: judge/<name>@<version>}`");
        }
        JudgeRequestTemplate template = requestTemplate(serviceName, configuration, stock);
        if (template != null) {
            configuration = new LinkedHashMap<>(configuration);
            configuration.remove(JudgeRequestTemplate.KEY);
        }
        LanguageModelParameters parameters =
                ParameterValidation.validated(NAME, serviceName, configuration)
                        .withResponseSchema(JudgeMaterial.judgementSchema());
        LmProvider provider = Providers.resolve(parameters.provider());
        if (!Providers.canSendSchema(provider)) {
            throw ParameterValidation.fail(serviceName, "provider '" + provider.name() + "' has "
                    + "no way to send a schema in this reader, and a judge's answer is imposed "
                    + "as one — choose a provider that supports structured output for the "
                    + "judge");
        }
        return new Declared(parameters, stock, template);
    }

    /** The judge's own user message, when it declares one, checked at load. */
    private static JudgeRequestTemplate requestTemplate(
            String serviceName, Map<String, Object> configuration, StockInstruction stock) {
        if (!configuration.containsKey(JudgeRequestTemplate.KEY)) {
            return null;
        }
        if (!(configuration.get(JudgeRequestTemplate.KEY) instanceof String text)
                || text.isEmpty()) {
            throw ParameterValidation.fail(serviceName, "`" + JudgeRequestTemplate.KEY + ":` is "
                    + "the judge's user message, inline or as `{file: <path>}`, and cannot be "
                    + "empty");
        }
        if (stock != null) {
            throw ParameterValidation.fail(serviceName, "`" + JudgeRequestTemplate.KEY + ":` "
                    + "cannot stand beside the stock instruction `" + stock.identifier()
                    + "` — a stock instruction is written against the default request; write "
                    + "the judge's own `system-prompt:` to use a template");
        }
        JudgeRequestTemplate.refusal(text).ifPresent(reason -> {
            throw ParameterValidation.fail(serviceName, "`" + JudgeRequestTemplate.KEY
                    + ":` is refused: " + reason);
        });
        return JudgeRequestTemplate.of(text);
    }

    /** The stock instruction a {@code {stock: <identifier>}} prompt names. */
    private static StockInstruction stockInstruction(String serviceName, Map<?, ?> form) {
        if (form.size() != 1 || !(form.get("stock") instanceof String identifier)) {
            throw ParameterValidation.fail(serviceName, "the stock form of `system-prompt:` is "
                    + "`{stock: judge/<name>@<version>}` and holds no other key");
        }
        String published = String.join(", ", JudgeMaterial.stockInstructions().keySet());
        if (!JudgeMaterial.isStockIdentifier(identifier)) {
            throw ParameterValidation.fail(serviceName, "`stock: " + identifier + "` is not a "
                    + "stock identifier — one has the shape `judge/<name>@<version>`; this "
                    + "release carries: " + published);
        }
        return JudgeMaterial.stockInstruction(identifier).orElseThrow(() ->
                ParameterValidation.fail(serviceName, "no stock instruction is published as `"
                        + identifier + "` — this release carries: " + published));
    }
}
