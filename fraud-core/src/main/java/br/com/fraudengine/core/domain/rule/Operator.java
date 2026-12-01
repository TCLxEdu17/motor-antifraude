package br.com.fraudengine.core.domain.rule;

/** Operadores de comparação numérica da DSL. */
public enum Operator {
    GT("gt"),
    GTE("gte"),
    LT("lt"),
    LTE("lte"),
    EQ("eq"),
    NEQ("neq");

    private final String code;

    Operator(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public boolean apply(double left, double right) {
        return switch (this) {
            case GT -> left > right;
            case GTE -> left >= right;
            case LT -> left < right;
            case LTE -> left <= right;
            case EQ -> Double.compare(left, right) == 0;
            case NEQ -> Double.compare(left, right) != 0;
        };
    }

    public static Operator fromCode(String code) {
        for (Operator op : values()) {
            if (op.code.equals(code)) {
                return op;
            }
        }
        return null;
    }
}
