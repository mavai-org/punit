package org.mavai.punit.lm.api;

import java.util.Map;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.decl.spi.ConfiguredJudge;
import org.mavai.punit.lm.LanguageModelJudgeServiceType;

/**
 * The factory: a language-model {@link Judge} from a configuration map
 * — a {@code type: language-model-judge} definition's
 * {@code configuration:} block, verbatim.
 *
 * <p>The map takes the keys of {@link LanguageModels#configure} except
 * {@code response-schema}, which is refused: every judge answers in
 * the family's judgement shape. {@code system-prompt} is the judge's
 * instruction as text, or a stock instruction as
 * {@code Map.of("stock", "judge/<name>@<version>")}. It goes through
 * the same validation, the same provider vetoes and the same
 * environment tier as the declarative route. A misfit configuration
 * throws at configure time, before any request.
 */
public final class Judges {

    private Judges() {}

    /**
     * Configures a judge.
     *
     * @param name the judge's name, unique among the judges of a contract
     * @param configuration the declarative configuration map
     * @throws org.mavai.punit.decl.ContractConfigurationException on
     *     any configuration misfit, with the declarative route's own
     *     refusal message
     */
    public static Judge configure(String name, Map<String, Object> configuration) {
        return ((ConfiguredJudge) new LanguageModelJudgeServiceType()
                .configure(name, configuration)).instrument();
    }
}
