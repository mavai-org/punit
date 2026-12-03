package org.mavai.punit.lm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.Set;
import org.mavai.outcome.Outcome;
import org.mavai.punit.api.judge.JudgeRequest;
import org.mavai.punit.api.judge.Judgement;
import org.mavai.punit.api.spec.DeliveryCause;

/**
 * What a judge is sent and what it answers.
 *
 * <p>The request: the judge's own instruction is the system message,
 * unchanged, and the user message is the fixed explanatory text, a
 * blank line, and one JSON object with the fields {@code input} (what
 * was sent to the service being assessed), {@code response} (what is
 * being assessed) and, only when the request carries one,
 * {@code rubric}. Every field is a string, so a response cannot close
 * its own field or pass for part of the request.
 *
 * <p>The answer: one JSON object holding exactly {@code reasoning}, a
 * string, and {@code verdict}, one of {@code pass}, {@code fail} and
 * {@code cannot-judge}.
 */
final class JudgeProtocol {

    private static final Set<String> ANSWER_FIELDS = Set.of("reasoning", "verdict");

    private JudgeProtocol() {}

    /**
     * The user message of one judge request. The object's keys stand
     * in the order input, response, rubric; an absent rubric is an
     * absent field, never {@code null}.
     */
    static String userMessage(JudgeRequest request) {
        StringBuilder message = new StringBuilder(JudgeMaterial.fixedRequestText())
                .append("\n\n{\n  \"input\": ").append(Json.quoted(request.input()))
                .append(",\n  \"response\": ").append(Json.quoted(request.response()));
        request.rubric().ifPresent(rubric ->
                message.append(",\n  \"rubric\": ").append(Json.quoted(rubric)));
        return message.append("\n}").toString();
    }

    /**
     * Reads a judge's raw answer. The order of the two fields is not
     * checked. An answer that does not fit is a failure stating why:
     * the judge delivered nothing usable, and it is not asked again —
     * asking until the answer fits would be sampling the judge twice.
     */
    static Outcome<Judgement> judgement(String answer) {
        Optional<JsonNode> parsed = Json.parsed(answer);
        if (parsed.isEmpty()) {
            return unusable("the judge's answer is not JSON");
        }
        JsonNode object = parsed.get();
        if (!object.isObject()) {
            return unusable("the judge's answer is not a JSON object");
        }
        if (object.size() != ANSWER_FIELDS.size()
                || !ANSWER_FIELDS.stream().allMatch(object::has)) {
            return unusable("the judge's answer does not hold exactly `reasoning` and `verdict`");
        }
        if (!object.get("reasoning").isTextual()) {
            return unusable("the judge's `reasoning` is not a string");
        }
        String reasoning = object.get("reasoning").asText();
        JsonNode verdict = object.get("verdict");
        return switch (verdict.isTextual() ? verdict.asText() : "") {
            case "pass" -> Outcome.ok(Judgement.pass(reasoning));
            case "fail" -> Outcome.ok(Judgement.fail(reasoning));
            case "cannot-judge" -> Outcome.ok(Judgement.cannotJudge(reasoning));
            default -> unusable(
                    "the judge's `verdict` is not one of pass, fail and cannot-judge");
        };
    }

    private static Outcome<Judgement> unusable(String message) {
        return DeliveryCause.UNUSABLE_RESPONSE.fail(message);
    }
}
