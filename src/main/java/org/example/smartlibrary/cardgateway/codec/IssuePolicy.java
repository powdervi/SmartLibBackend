package org.example.smartlibrary.cardgateway.codec;

/**
 * 8-byte borrowing policy written by ISSUE_CARD (Contract 3.1):
 * {@code maxBooks:1 | loanDays:1 | finePerDay:2 BE | debtThreshold:4 BE}.
 */
public record IssuePolicy(int maxBooks, int loanDays, int finePerDayVnd, long debtThresholdVnd) {

    /** Default from the specification: 5 books, 14 days, 2,000 VND/day, 50,000 VND → 05 0E 07 D0 00 00 C3 50. */
    public static final IssuePolicy DEFAULT = new IssuePolicy(5, 14, 2_000, 50_000L);

    public IssuePolicy {
        BinaryFields.requireRange("maxBooks", maxBooks, 1, 0xFF);
        BinaryFields.requireRange("loanDays", loanDays, 1, 0xFF);
        BinaryFields.requireRange("finePerDayVnd", finePerDayVnd, 0, 0xFFFF);
        BinaryFields.requireRange("debtThresholdVnd", debtThresholdVnd, 0, 0xFFFF_FFFFL);
    }

    public byte[] encode() {
        byte[] out = new byte[8];
        out[0] = (byte) maxBooks;
        out[1] = (byte) loanDays;
        BinaryFields.putUnsigned(out, 2, 2, finePerDayVnd);
        BinaryFields.putUnsigned(out, 4, 4, debtThresholdVnd);
        return out;
    }
}
