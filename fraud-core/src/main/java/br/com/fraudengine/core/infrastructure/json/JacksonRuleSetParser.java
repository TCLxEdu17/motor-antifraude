package br.com.fraudengine.core.infrastructure.json;

import br.com.fraudengine.core.application.exception.InvalidRuleSetException;
import br.com.fraudengine.core.application.port.out.RuleSetParser;
import br.com.fraudengine.core.domain.rule.Condition;
import br.com.fraudengine.core.domain.rule.Condition.NumericField;
import br.com.fraudengine.core.domain.rule.Condition.NumericOperand;
import br.com.fraudengine.core.domain.rule.Condition.TextField;
import br.com.fraudengine.core.domain.rule.Condition.TextOperand;
import br.com.fraudengine.core.domain.rule.Operator;
import br.com.fraudengine.core.domain.rule.Rule;
import br.com.fraudengine.core.domain.rule.RuleMode;
import br.com.fraudengine.core.domain.rule.RuleSet;
import br.com.fraudengine.core.domain.transaction.TimeWindow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Traduz a DSL de regras (JSON) para a árvore de {@link Condition}.
 *
 * <p>Toda a validação acontece aqui, antes de o conjunto chegar ao motor. Um conjunto inválido é
 * recusado inteiro, com a mensagem apontando o caminho do erro, e o motor continua com a versão
 * anterior. Exemplo de regra:
 *
 * <pre>{@code
 * { "id": "valor-alto-dispositivo-novo", "mode": "ACTIVE", "weight": 50,
 *   "when": { "all": [ { "amount": { "gt": 200000 } }, { "newDevice": true } ] } }
 * }</pre>
 *
 * Veja {@code docs/REGRAS-DSL.md} para a referência completa.
 */
public final class JacksonRuleSetParser implements RuleSetParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public RuleSet parse(String json) {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new InvalidRuleSetException("JSON malformado: " + e.getOriginalMessage(), e);
        }
        if (root == null || !root.isObject()) {
            throw new InvalidRuleSetException("$: esperado um objeto JSON");
        }
        long version = requiredLong(root, "version", "$");
        int alertThreshold = (int) requiredLong(root, "alertThreshold", "$");
        int highThreshold = (int) requiredLong(root, "highSeverityThreshold", "$");
        JsonNode rulesNode = root.get("rules");
        if (rulesNode == null || !rulesNode.isArray()) {
            throw new InvalidRuleSetException("$.rules: esperado um array");
        }
        List<Rule> rules = new ArrayList<>();
        for (int i = 0; i < rulesNode.size(); i++) {
            rules.add(parseRule(rulesNode.get(i), "$.rules[" + i + "]"));
        }
        try {
            return new RuleSet(version, alertThreshold, highThreshold, rules);
        } catch (IllegalArgumentException e) {
            throw new InvalidRuleSetException("$: " + e.getMessage(), e);
        }
    }

    private Rule parseRule(JsonNode node, String path) {
        if (!node.isObject()) {
            throw new InvalidRuleSetException(path + ": esperado um objeto");
        }
        String id = requiredText(node, "id", path);
        String description = node.hasNonNull("description") ? node.get("description").asText() : id;
        String modeText = node.hasNonNull("mode") ? node.get("mode").asText() : "SHADOW";
        RuleMode mode;
        try {
            mode = RuleMode.valueOf(modeText.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidRuleSetException(path + ".mode: use ACTIVE, SHADOW ou DISABLED");
        }
        int weight = (int) requiredLong(node, "weight", path);
        JsonNode when = node.get("when");
        if (when == null) {
            throw new InvalidRuleSetException(path + ".when: obrigatório");
        }
        Condition condition = parseCondition(when, path + ".when");
        try {
            return new Rule(id, description, mode, weight, condition);
        } catch (IllegalArgumentException e) {
            throw new InvalidRuleSetException(path + ": " + e.getMessage(), e);
        }
    }

    Condition parseCondition(JsonNode node, String path) {
        if (!node.isObject() || node.size() != 1) {
            throw new InvalidRuleSetException(path + ": cada condição deve ter exatamente uma chave");
        }
        Map.Entry<String, JsonNode> entry = node.fields().next();
        String key = entry.getKey();
        JsonNode value = entry.getValue();
        String here = path + "." + key;
        try {
            return switch (key) {
                case "all" -> new Condition.All(parseList(value, here));
                case "any" -> new Condition.Any(parseList(value, here));
                case "not" -> new Condition.Not(parseCondition(value, here));
                case "amount" -> parseNumeric(NumericField.AMOUNT, value, here, true);
                case "hour" -> parseHour(value, here);
                case "currency" -> parseText(TextField.CURRENCY, value, here);
                case "channel" -> parseText(TextField.CHANNEL, value, here);
                case "country" -> parseText(TextField.COUNTRY, value, here);
                case "mcc" -> parseText(TextField.MCC, value, here);
                case "merchant" -> parseText(TextField.MERCHANT, value, here);
                case "txCount" -> parseTxCount(value, here);
                case "amountSum" -> parseAmountSum(value, here);
                case "travelSpeedKmh" -> parseTravelSpeed(value, here);
                case "newDevice" -> parseNewDevice(value, here);
                default -> throw new InvalidRuleSetException(here + ": condição desconhecida");
            };
        } catch (IllegalArgumentException e) {
            // validações dos próprios records (ex.: horário inválido) viram erro com caminho
            throw new InvalidRuleSetException(here + ": " + e.getMessage(), e);
        }
    }

    private List<Condition> parseList(JsonNode value, String path) {
        if (!value.isArray() || value.isEmpty()) {
            throw new InvalidRuleSetException(path + ": esperado um array com ao menos uma condição");
        }
        List<Condition> list = new ArrayList<>();
        for (int i = 0; i < value.size(); i++) {
            list.add(parseCondition(value.get(i), path + "[" + i + "]"));
        }
        return list;
    }

    private Condition parseNumeric(NumericField field, JsonNode value, String path, boolean allowProfile) {
        OpAndValue ov = singleOperator(value, path, Set.of());
        NumericOperand operand;
        if (ov.value().isNumber()) {
            operand = new NumericOperand.Literal(ov.value().asDouble());
        } else if (allowProfile && ov.value().isObject() && ov.value().has("avgTicketTimes")) {
            JsonNode times = ov.value().get("avgTicketTimes");
            if (!times.isNumber() || times.asDouble() <= 0) {
                throw new InvalidRuleSetException(path + ".avgTicketTimes: esperado número positivo");
            }
            operand = new NumericOperand.AvgTicketTimes(times.asDouble());
        } else {
            throw new InvalidRuleSetException(path + "." + ov.op().code()
                    + ": esperado número" + (allowProfile ? " ou { \"avgTicketTimes\": N }" : ""));
        }
        return new Condition.NumericCompare(field, ov.op(), operand);
    }

    private Condition parseHour(JsonNode value, String path) {
        if (value.isObject() && value.has("between")) {
            JsonNode range = value.get("between");
            if (!range.isArray() || range.size() != 2 || !range.get(0).isInt() || !range.get(1).isInt()) {
                throw new InvalidRuleSetException(path + ".between: esperado [inicio, fim] em horas inteiras");
            }
            return new Condition.HourBetween(range.get(0).asInt(), range.get(1).asInt());
        }
        return parseNumeric(NumericField.HOUR, value, path, false);
    }

    private Condition parseText(TextField field, JsonNode value, String path) {
        if (!value.isObject() || value.size() != 1) {
            throw new InvalidRuleSetException(path + ": use exatamente um de eq, neq, in, notIn");
        }
        Map.Entry<String, JsonNode> e = value.fields().next();
        String op = e.getKey();
        JsonNode arg = e.getValue();
        return switch (op) {
            case "eq", "neq" -> new Condition.TextCompare(field, op.equals("eq"), textOperand(arg, path + "." + op));
            case "in", "notIn" -> new Condition.TextIn(field, textSet(arg, path + "." + op), op.equals("notIn"));
            default -> throw new InvalidRuleSetException(path + "." + op + ": use eq, neq, in ou notIn");
        };
    }

    private TextOperand textOperand(JsonNode arg, String path) {
        if (arg.isTextual() && !arg.asText().isBlank()) {
            return new TextOperand.Literal(arg.asText());
        }
        if (arg.isObject() && "homeCountry".equals(arg.path("profile").asText())) {
            return new TextOperand.HomeCountry();
        }
        throw new InvalidRuleSetException(path + ": esperado texto ou { \"profile\": \"homeCountry\" }");
    }

    private Set<String> textSet(JsonNode arg, String path) {
        if (!arg.isArray() || arg.isEmpty()) {
            throw new InvalidRuleSetException(path + ": esperado array de textos não vazio");
        }
        Set<String> values = new LinkedHashSet<>();
        for (JsonNode n : arg) {
            if (!n.isTextual()) {
                throw new InvalidRuleSetException(path + ": todos os valores devem ser texto");
            }
            values.add(n.asText());
        }
        return values;
    }

    private Condition parseTxCount(JsonNode value, String path) {
        TimeWindow window = window(value, path);
        OpAndValue ov = singleOperator(value, path, Set.of("window"));
        return new Condition.TxCount(window, ov.op(), positiveLong(ov, path));
    }

    private Condition parseAmountSum(JsonNode value, String path) {
        TimeWindow window = window(value, path);
        OpAndValue ov = singleOperator(value, path, Set.of("window"));
        return new Condition.AmountSum(window, ov.op(), positiveLong(ov, path));
    }

    private Condition parseTravelSpeed(JsonNode value, String path) {
        OpAndValue ov = singleOperator(value, path, Set.of());
        if (!ov.value().isNumber() || ov.value().asDouble() <= 0) {
            throw new InvalidRuleSetException(path + "." + ov.op().code() + ": esperado número positivo");
        }
        return new Condition.TravelSpeed(ov.op(), ov.value().asDouble());
    }

    private Condition parseNewDevice(JsonNode value, String path) {
        if (!value.isBoolean()) {
            throw new InvalidRuleSetException(path + ": esperado true ou false");
        }
        return new Condition.NewDevice(value.asBoolean());
    }

    // ---------------------------------------------------------------- helpers

    private record OpAndValue(Operator op, JsonNode value) {
    }

    private OpAndValue singleOperator(JsonNode node, String path, Set<String> ignored) {
        if (!node.isObject()) {
            throw new InvalidRuleSetException(path + ": esperado objeto com um operador (gt, gte, lt, lte, eq, neq)");
        }
        OpAndValue found = null;
        Iterator<Map.Entry<String, JsonNode>> it = node.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            if (ignored.contains(e.getKey())) {
                continue;
            }
            Operator op = Operator.fromCode(e.getKey());
            if (op == null) {
                throw new InvalidRuleSetException(path + "." + e.getKey() + ": operador desconhecido");
            }
            if (found != null) {
                throw new InvalidRuleSetException(path + ": use apenas um operador por condição");
            }
            found = new OpAndValue(op, e.getValue());
        }
        if (found == null) {
            throw new InvalidRuleSetException(path + ": falta o operador (gt, gte, lt, lte, eq, neq)");
        }
        return found;
    }

    private TimeWindow window(JsonNode value, String path) {
        if (!value.isObject() || !value.hasNonNull("window")) {
            throw new InvalidRuleSetException(path + ".window: obrigatório (1m, 10m ou 1h)");
        }
        try {
            return TimeWindow.fromCode(value.get("window").asText());
        } catch (IllegalArgumentException e) {
            throw new InvalidRuleSetException(path + ".window: " + e.getMessage(), e);
        }
    }

    private long positiveLong(OpAndValue ov, String path) {
        if (!ov.value().canConvertToLong() || ov.value().asLong() < 0) {
            throw new InvalidRuleSetException(path + "." + ov.op().code() + ": esperado inteiro não negativo");
        }
        return ov.value().asLong();
    }

    private static long requiredLong(JsonNode node, String field, String path) {
        JsonNode v = node.get(field);
        if (v == null || !v.canConvertToLong()) {
            throw new InvalidRuleSetException(path + "." + field + ": obrigatório e numérico");
        }
        return v.asLong();
    }

    private static String requiredText(JsonNode node, String field, String path) {
        JsonNode v = node.get(field);
        if (v == null || !v.isTextual() || v.asText().isBlank()) {
            throw new InvalidRuleSetException(path + "." + field + ": obrigatório");
        }
        return v.asText();
    }
}
