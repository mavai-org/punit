package org.mavai.punit.decl.internal.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.TokenTracker;
import org.mavai.punit.api.judge.Judge;
import org.mavai.punit.api.judge.JudgeAnswer;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.judge.RubricUse;
import org.mavai.punit.decl.spi.ConfiguredJudge;
import org.mavai.punit.decl.spi.ConfiguredService;
import org.mavai.punit.decl.spi.ServiceType;

/**
 * A judge for tests, with no model behind it. It passes a response that
 * contains its {@code pass-when:} text and fails any other; with
 * {@code rubric-use: required} it passes a response that contains the
 * rubric. Every request it receives is kept in {@link #ASKED}.
 */
public class ScriptedJudgeServiceType implements ServiceType {

    /** Every request put to a scripted judge, as "name|input|response|rubric". */
    static final List<String> ASKED = new ArrayList<>();

    /** Appended to every scripted judge's fingerprint when set. */
    static final String REVISION_PROPERTY = "punit.test.scripted-judge.revision";

    @Override
    public String name() {
        return "scripted-judge";
    }

    @Override
    public ConfiguredService configure(String serviceName, Map<String, Object> configuration) {
        String passWhen = String.valueOf(configuration.getOrDefault("pass-when", ""));
        String cannotJudgeWhen =
                String.valueOf(configuration.getOrDefault("cannot-judge-when", "\u0000"));
        RubricUse rubricUse = switch (String.valueOf(
                configuration.getOrDefault("rubric-use", "unstated"))) {
            case "required" -> RubricUse.REQUIRED;
            case "none" -> RubricUse.NONE;
            default -> RubricUse.UNSTATED;
        };
        Judge judge = new Judge() {
            @Override public String name() {
                return serviceName;
            }

            @Override public String fingerprint() {
                // A test changes the judge between two runs through this property.
                return Integer.toHexString(configuration.hashCode())
                        + System.getProperty(REVISION_PROPERTY, "");
            }

            @Override public RubricUse rubricUse() {
                return rubricUse;
            }

            @Override public JudgeAnswer judge(JudgeRequest request, TokenTracker tracker) {
                synchronized (ASKED) {
                    ASKED.add(serviceName + "|" + request.input() + "|" + request.response()
                            + "|" + request.rubric().orElse(""));
                }
                if (request.response().contains(cannotJudgeWhen)) {
                    return JudgeAnswer.of(Judgement.cannotJudge("the response is unclear"));
                }
                String needed = request.rubric().orElse(passWhen);
                return JudgeAnswer.of(request.response().contains(needed)
                        ? Judgement.pass()
                        : Judgement.fail("the response lacks '" + needed + "'"));
            }
        };
        return new ConfiguredJudge() {
            @Override public Judge instrument() {
                return judge;
            }

            @Override public Optional<String> declarationWarning() {
                return configuration.containsKey("warning")
                        ? Optional.of(String.valueOf(configuration.get("warning")))
                        : Optional.empty();
            }

            @Override public Outcome<String> invoke(Object input) {
                return Outcome.fail("scripted-judge", "not run as a service in these tests");
            }
        };
    }
}
