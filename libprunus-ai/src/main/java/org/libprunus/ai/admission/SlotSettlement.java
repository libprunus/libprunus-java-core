package org.libprunus.ai.admission;

enum SlotSettlement {
    RELEASE("slot release"),
    RECOVERY("slot recovery");

    private final String subject;

    SlotSettlement(String subject) {
        this.subject = subject;
    }

    String subject() {
        return subject;
    }
}
