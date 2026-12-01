package br.com.fraudengine.core.application.exception;

/** Conjunto de regras rejeitado na validação. A mensagem indica o caminho do erro no JSON. */
public class InvalidRuleSetException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidRuleSetException(String message) {
        super(message);
    }

    public InvalidRuleSetException(String message, Throwable cause) {
        super(message, cause);
    }
}
