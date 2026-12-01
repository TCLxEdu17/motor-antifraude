package br.com.fraudengine.core.domain.rule;

import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.TimeWindow;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Condição de uma regra. É uma árvore: condições simples nas folhas, {@code all}/{@code any}/{@code not}
 * nos nós. A DSL em JSON é traduzida para esta árvore uma única vez, quando o conjunto de regras é
 * carregado, e não a cada evento.
 *
 * <p>O conjunto de tipos é fechado ({@code sealed}) de propósito: a regra é dado, mas o que ela pode
 * fazer é limitado. Não existe execução de código arbitrário vindo de configuração.
 */
public sealed interface Condition {

    Truth test(EvaluationContext ctx);

    // ---------------------------------------------------------------- composição

    record All(List<Condition> conditions) implements Condition {
        public All {
            conditions = List.copyOf(conditions);
            if (conditions.isEmpty()) {
                throw new IllegalArgumentException("'all' precisa de ao menos uma condição");
            }
        }

        @Override
        public Truth test(EvaluationContext ctx) {
            Truth result = Truth.TRUE;
            for (Condition c : conditions) {
                result = result.and(c.test(ctx));
                if (result == Truth.FALSE) {
                    return Truth.FALSE; // curto-circuito
                }
            }
            return result;
        }
    }

    record Any(List<Condition> conditions) implements Condition {
        public Any {
            conditions = List.copyOf(conditions);
            if (conditions.isEmpty()) {
                throw new IllegalArgumentException("'any' precisa de ao menos uma condição");
            }
        }

        @Override
        public Truth test(EvaluationContext ctx) {
            Truth result = Truth.FALSE;
            for (Condition c : conditions) {
                result = result.or(c.test(ctx));
                if (result == Truth.TRUE) {
                    return Truth.TRUE; // curto-circuito
                }
            }
            return result;
        }
    }

    record Not(Condition condition) implements Condition {
        public Not {
            Objects.requireNonNull(condition);
        }

        @Override
        public Truth test(EvaluationContext ctx) {
            return condition.test(ctx).not();
        }
    }

    // ---------------------------------------------------------------- sem estado

    enum NumericField {
        AMOUNT, HOUR;

        Double read(EvaluationContext ctx) {
            return switch (this) {
                case AMOUNT -> (double) ctx.transaction().amountCents();
                case HOUR -> (double) ctx.localHour();
            };
        }
    }

    enum TextField {
        CURRENCY, CHANNEL, COUNTRY, MCC, MERCHANT;

        String read(Transaction tx) {
            String value = switch (this) {
                case CURRENCY -> tx.currency();
                case CHANNEL -> tx.channel().name();
                case COUNTRY -> tx.country();
                case MCC -> tx.mcc();
                case MERCHANT -> tx.merchantId();
            };
            return value == null ? null : value.toUpperCase(Locale.ROOT);
        }
    }

    /** Lado direito de uma comparação numérica: um valor fixo ou um múltiplo do perfil do cliente. */
    sealed interface NumericOperand {
        /** @return o valor, ou {@code null} se depende de um dado que não existe */
        Double resolve(EvaluationContext ctx);

        record Literal(double value) implements NumericOperand {
            @Override
            public Double resolve(EvaluationContext ctx) {
                return value;
            }
        }

        /** Threshold dinâmico: "N vezes o ticket médio deste cliente". */
        record AvgTicketTimes(double multiplier) implements NumericOperand {
            @Override
            public Double resolve(EvaluationContext ctx) {
                Features.CustomerProfile profile = ctx.features().profile();
                if (profile == null || profile.avgTicketCents() <= 0) {
                    return null;
                }
                return profile.avgTicketCents() * multiplier;
            }
        }
    }

    sealed interface TextOperand {
        String resolve(EvaluationContext ctx);

        record Literal(String value) implements TextOperand {
            public Literal {
                value = value.toUpperCase(Locale.ROOT);
            }

            @Override
            public String resolve(EvaluationContext ctx) {
                return value;
            }
        }

        record HomeCountry() implements TextOperand {
            @Override
            public String resolve(EvaluationContext ctx) {
                Features.CustomerProfile profile = ctx.features().profile();
                return profile == null || profile.homeCountry() == null
                        ? null
                        : profile.homeCountry().toUpperCase(Locale.ROOT);
            }
        }
    }

    record NumericCompare(NumericField field, Operator op, NumericOperand operand) implements Condition {
        @Override
        public Truth test(EvaluationContext ctx) {
            Double left = field.read(ctx);
            Double right = operand.resolve(ctx);
            if (left == null || right == null) {
                return Truth.UNKNOWN;
            }
            return Truth.of(op.apply(left, right));
        }
    }

    record TextCompare(TextField field, boolean equal, TextOperand operand) implements Condition {
        @Override
        public Truth test(EvaluationContext ctx) {
            String left = field.read(ctx.transaction());
            String right = operand.resolve(ctx);
            if (left == null || right == null) {
                return Truth.UNKNOWN;
            }
            return Truth.of(left.equals(right) == equal);
        }
    }

    record TextIn(TextField field, Set<String> values, boolean negate) implements Condition {
        public TextIn {
            values = Set.copyOf(values.stream().map(v -> v.toUpperCase(Locale.ROOT)).toList());
            if (values.isEmpty()) {
                throw new IllegalArgumentException("lista de valores vazia");
            }
        }

        @Override
        public Truth test(EvaluationContext ctx) {
            String value = field.read(ctx.transaction());
            if (value == null) {
                return Truth.UNKNOWN;
            }
            return Truth.of(values.contains(value) != negate);
        }
    }

    /** Hora local entre {@code from} (inclusive) e {@code to} (exclusive). Aceita virar a meia-noite. */
    record HourBetween(int from, int to) implements Condition {
        public HourBetween {
            if (from < 0 || from > 23 || to < 0 || to > 24 || from == to) {
                throw new IllegalArgumentException("horário inválido: " + from + " a " + to);
            }
        }

        @Override
        public Truth test(EvaluationContext ctx) {
            int hour = ctx.localHour();
            boolean inside = from < to ? hour >= from && hour < to : hour >= from || hour < to;
            return Truth.of(inside);
        }
    }

    // ---------------------------------------------------------------- com estado

    /** Velocidade: quantas transações a conta fez na janela, contando a atual. */
    record TxCount(TimeWindow window, Operator op, long threshold) implements Condition {
        @Override
        public Truth test(EvaluationContext ctx) {
            if (!ctx.features().available()) {
                return Truth.UNKNOWN;
            }
            Long count = ctx.features().txCountByWindow().get(window);
            return count == null ? Truth.UNKNOWN : Truth.of(op.apply(count, threshold));
        }
    }

    /** Soma dos valores na janela, contando a atual, em centavos. */
    record AmountSum(TimeWindow window, Operator op, long thresholdCents) implements Condition {
        @Override
        public Truth test(EvaluationContext ctx) {
            if (!ctx.features().available()) {
                return Truth.UNKNOWN;
            }
            Long sum = ctx.features().amountSumByWindow().get(window);
            return sum == null ? Truth.UNKNOWN : Truth.of(op.apply(sum, thresholdCents));
        }
    }

    /** Deslocamento impossível: velocidade implícita desde a última transação localizada. */
    record TravelSpeed(Operator op, double kmh) implements Condition {
        @Override
        public Truth test(EvaluationContext ctx) {
            if (!ctx.transaction().hasLocation()) {
                return Truth.FALSE; // a regra não se aplica
            }
            if (!ctx.features().available()) {
                return Truth.UNKNOWN;
            }
            Double speed = ctx.travelSpeedKmh();
            return speed == null ? Truth.FALSE : Truth.of(op.apply(speed, kmh));
        }
    }

    /** Dispositivo nunca visto nesta conta. */
    record NewDevice(boolean expected) implements Condition {
        @Override
        public Truth test(EvaluationContext ctx) {
            if (!ctx.transaction().hasDevice()) {
                return Truth.FALSE; // a regra não se aplica
            }
            Boolean known = ctx.features().deviceKnown();
            if (!ctx.features().available() || known == null) {
                return Truth.UNKNOWN;
            }
            boolean isNew = !known;
            return Truth.of(isNew == expected);
        }
    }
}
