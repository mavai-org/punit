package org.mavai.punit.lm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import org.mavai.punit.lm.api.LmReply;

/** Exact decimal validation of a System One named choice. */
final class SystemOneChoice {
    private static final ObjectMapper EXACT = new ObjectMapper().enable(
            DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
            DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
            DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final BigDecimal TOLERANCE = new BigDecimal("0.000001");

    private SystemOneChoice() {}

    static LmReply decode(String raw, String model, String name, Set<String> labels) {
        return decode(raw, model, name, labels, null, null);
    }

    static LmReply decode(String raw, String model, String name, Set<String> labels, String judge, String revision) {
        JsonNode body;
        try {
            body = EXACT.readTree(raw);
        } catch (JsonProcessingException e) {
            throw invalid("malformed JSON");
        }
        if (judge != null && body != null && ((body.has("model") && !model.equals(body.path("model").textValue()))
                || (revision != null && body.has("revision") && !revision.equals(body.path("revision").textValue())))) {
            throw new org.mavai.punit.api.judge.JudgeDefectException(
                    judge, "returned model or revision disagrees with its binding", null);
        }
        if (body == null || !model.equals(body.path("model").textValue())) {
            throw invalid("model revision");
        }
        JsonNode answers = body.path("answers");
        JsonNode answer = answers.path(name);
        if (answers.size() != 1 || !"choice".equals(answer.path("type").textValue())) {
            throw invalid("named choice");
        }
        probability(answer.path("confidence"));
        JsonNode scores = answer.path("probabilities");
        if (!scores.isObject() || scores.size() != labels.size()) {
            throw invalid("label coverage");
        }
        BigDecimal maximum = BigDecimal.valueOf(-1);
        BigDecimal sum = BigDecimal.ZERO;
        Set<String> winners = new HashSet<>();
        for (String label : labels) {
            BigDecimal p = probability(scores.path(label));
            sum = sum.add(p);
            int order = p.compareTo(maximum);
            if (order > 0) {
                winners.clear();
                maximum = p;
            }
            if (order >= 0) {
                winners.add(label);
            }
        }
        if (sum.subtract(BigDecimal.ONE).abs().compareTo(TOLERANCE) > 0
                || !winners.contains(answer.path("choice").textValue())) {
            throw invalid("probability sum or winner");
        }
        ObjectNode result = EXACT.createObjectNode();
        ObjectNode row = result.putObject("answers").putObject(name);
        boolean selected = winners.size() == 1;
        row.put("status", selected ? "selected" : "tie");
        row.put("label", selected ? winners.iterator().next() : null);
        row.set("probabilities", scores);
        JsonNode usage = body.path("usage");
        return LmReply.of(Json.write(result), tokens(usage.path("input_tokens")),
                tokens(usage.path("output_tokens")));
    }

    static org.mavai.punit.api.judge.Judgement.Choice judgement(String canonical, String question) {
        try {
            JsonNode row = EXACT.readTree(canonical).path("answers").path(question);
            String status = row.path("status").textValue();
            String label = row.path("label").textValue();
            return new org.mavai.punit.api.judge.Judgement.Choice(status, label,
                    label == null ? null : probability(row.path("probabilities").path(label)));
        } catch (JsonProcessingException invalid) {
            throw invalid("canonical choice");
        }
    }

    private static BigDecimal probability(JsonNode node) {
        if (!node.isNumber()) {
            throw invalid("missing probability");
        }
        BigDecimal p = node.decimalValue();
        if (p.signum() < 0 || p.compareTo(BigDecimal.ONE) > 0) {
            throw invalid("probability out of range");
        }
        return p;
    }

    private static long tokens(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0) {
            throw invalid("token usage");
        }
        return node.longValue();
    }

    private static ServiceDeliveryException invalid(String field) {
        return new ServiceDeliveryException("unusable System One response: " + field);
    }
}
