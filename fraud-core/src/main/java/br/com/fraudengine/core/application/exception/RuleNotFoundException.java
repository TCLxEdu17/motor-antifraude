package br.com.fraudengine.core.application.exception;

/** A regra pedida não existe no conjunto em uso. */
public class RuleNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RuleNotFoundException(String ruleId) {
        super("regra não encontrada: " + ruleId);
    }
}
