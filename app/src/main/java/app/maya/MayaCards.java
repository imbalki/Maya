package app.maya;

/** S0 compile stub; piece S5 fills in the approved cards, their answers, and spoken-versus-tapped evidence. */
final class MayaCards {
    private MayaCards() {
    }

    enum Action { CALL, SEND, PAY, DELETE, PUBLIC_POST, PHONE_COMMAND, OTHER }

    /** There is deliberately no YES answer in the empty base. */
    enum Decision { ASK, NO }

    /** Unknown and unimplemented actions ask; nothing is approved by this stub. */
    static Decision approval(Action action) {
        return Decision.ASK;
    }
}
