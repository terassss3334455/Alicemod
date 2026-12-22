package net.teramods.alicemod.sovereign;

/** Pure transition policy shared by transaction execution and its standalone tests. */
public final class SovereignAttackTransactionStateMachine {
    public enum State {
        CREATED, VALIDATED, EXECUTING, COMMITTED, VERIFIED,
        FAILED, RECOVERY_PENDING, RECOVERED
    }

    private SovereignAttackTransactionStateMachine() { }

    public static boolean canTransition(State from, State to) {
        if (from == null || to == null || from == to) return false;
        return switch (from) {
            case CREATED -> to == State.VALIDATED || to == State.FAILED || to == State.RECOVERY_PENDING;
            case VALIDATED -> to == State.EXECUTING || to == State.FAILED || to == State.RECOVERY_PENDING;
            case EXECUTING -> to == State.COMMITTED || to == State.FAILED || to == State.RECOVERY_PENDING;
            case COMMITTED -> to == State.VERIFIED || to == State.RECOVERY_PENDING;
            case RECOVERY_PENDING -> to == State.RECOVERED || to == State.FAILED;
            case RECOVERED -> to == State.VERIFIED || to == State.FAILED;
            case VERIFIED, FAILED -> false;
        };
    }

    public static boolean isTerminal(State state) {
        return state == State.VERIFIED || state == State.FAILED;
    }
}
