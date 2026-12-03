package org.example.smartlibrary.cardgateway.apdu;

import lombok.Getter;

/** The card answered with a status word other than 9000. A non-9000 SW is never a successful transaction. */
@Getter
public class CardCommandException extends RuntimeException {

    private final String command;
    private final int sw;
    private final CardRejection rejection;

    public CardCommandException(String command, int sw, CardRejection rejection) {
        super(command + " rejected by card: SW=" + String.format("%04X", sw) + " (" + rejection + ")");
        this.command = command;
        this.sw = sw;
        this.rejection = rejection;
    }

    /** Remaining PIN/PUK tries for {@link CardRejection#WRONG_SECRET}, otherwise -1. */
    public int remainingTries() {
        return rejection == CardRejection.WRONG_SECRET ? StatusWords.remainingTries(sw) : -1;
    }
}
