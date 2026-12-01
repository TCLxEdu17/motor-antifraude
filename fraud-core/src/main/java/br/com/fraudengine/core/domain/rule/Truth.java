package br.com.fraudengine.core.domain.rule;

/**
 * Lógica de três valores: verdadeiro, falso ou indeterminado.
 *
 * <p>Uma condição fica {@link #UNKNOWN} quando falta dado para decidir, por exemplo quando o
 * store de estado está fora do ar ou o cliente não tem perfil ainda. Isso evita duas coisas
 * ruins: disparar alerta por falta de dado (falso positivo) e esconder que a avaliação foi parcial.
 */
public enum Truth {
    TRUE,
    FALSE,
    UNKNOWN;

    public static Truth of(boolean value) {
        return value ? TRUE : FALSE;
    }

    public Truth and(Truth other) {
        if (this == FALSE || other == FALSE) {
            return FALSE;
        }
        if (this == UNKNOWN || other == UNKNOWN) {
            return UNKNOWN;
        }
        return TRUE;
    }

    public Truth or(Truth other) {
        if (this == TRUE || other == TRUE) {
            return TRUE;
        }
        if (this == UNKNOWN || other == UNKNOWN) {
            return UNKNOWN;
        }
        return FALSE;
    }

    public Truth not() {
        return switch (this) {
            case TRUE -> FALSE;
            case FALSE -> TRUE;
            case UNKNOWN -> UNKNOWN;
        };
    }
}
