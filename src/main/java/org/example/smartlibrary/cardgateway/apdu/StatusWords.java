package org.example.smartlibrary.cardgateway.apdu;

/** Status words of APDU Contract v1.0, section 4. */
public final class StatusWords {

    public static final int SUCCESS = 0x9000;
    public static final int WRONG_SECRET_PREFIX = 0x63C0;      // 63Cx: wrong PIN/PUK, x tries left
    public static final int AUTH_BLOCKED = 0x6983;              // PIN blocked / card destroyed
    public static final int SECURITY_NOT_SATISFIED = 0x6982;    // VERIFY_PIN required
    public static final int CONDITIONS_NOT_SATISFIED = 0x6985;
    public static final int CARD_EXPIRED = 0x6901;
    public static final int BORROW_LIMIT_REACHED = 0x6902;
    public static final int DEBT_OVER_THRESHOLD = 0x6903;
    public static final int OVERDUE_BOOK = 0x6904;
    public static final int COPY_ALREADY_BORROWED = 0x6905;
    public static final int BALANCE_LIMIT_EXCEEDED = 0x6906;
    public static final int WRONG_DATA = 0x6A80;
    public static final int NOT_ENOUGH_MEMORY = 0x6A84;
    public static final int INCORRECT_P1P2 = 0x6A86;
    public static final int REFERENCED_DATA_NOT_FOUND = 0x6A88;
    public static final int FILE_OR_APPLET_NOT_FOUND = 0x6A82;
    public static final int WRONG_LENGTH = 0x6700;
    public static final int INS_NOT_SUPPORTED = 0x6D00;
    public static final int CLA_NOT_SUPPORTED = 0x6E00;
    public static final int UNKNOWN_ERROR = 0x6F00;

    private StatusWords() {
    }

    public static boolean isWrongSecret(int sw) {
        return (sw & 0xFFF0) == WRONG_SECRET_PREFIX;
    }

    public static int remainingTries(int sw) {
        return sw & 0x000F;
    }
}
