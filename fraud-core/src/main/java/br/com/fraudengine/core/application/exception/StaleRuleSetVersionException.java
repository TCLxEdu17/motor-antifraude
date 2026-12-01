package br.com.fraudengine.core.application.exception;

/** A versão proposta não é maior que a que está em uso. */
public class StaleRuleSetVersionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final long proposed;
    private final long current;

    public StaleRuleSetVersionException(long proposed, long current) {
        super("versão " + proposed + " não é maior que a atual " + current);
        this.proposed = proposed;
        this.current = current;
    }

    public long proposed() {
        return proposed;
    }

    public long current() {
        return current;
    }
}
