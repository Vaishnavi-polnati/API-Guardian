package dev.apiguardian.core;

/** Which severities make the check fail. */
public enum FailOn {
    BREAKING, RISKY, NONE;

    public boolean passes(int breaking, int risky) {
        return switch (this) {
            case BREAKING -> breaking == 0;
            case RISKY -> breaking == 0 && risky == 0;
            case NONE -> true;
        };
    }
}
