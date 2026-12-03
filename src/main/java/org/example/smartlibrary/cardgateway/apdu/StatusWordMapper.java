package org.example.smartlibrary.cardgateway.apdu;

import java.util.Map;

import static org.example.smartlibrary.cardgateway.apdu.StatusWords.*;

/** Maps status words to {@link CardRejection} and enforces "only 9000 is success". */
public final class StatusWordMapper {

    private static final Map<Integer, CardRejection> EXACT = Map.ofEntries(
            Map.entry(AUTH_BLOCKED, CardRejection.AUTH_BLOCKED),
            Map.entry(SECURITY_NOT_SATISFIED, CardRejection.PIN_REQUIRED),
            Map.entry(CONDITIONS_NOT_SATISFIED, CardRejection.CONDITIONS_NOT_SATISFIED),
            Map.entry(CARD_EXPIRED, CardRejection.CARD_EXPIRED),
            Map.entry(BORROW_LIMIT_REACHED, CardRejection.BORROW_LIMIT_REACHED),
            Map.entry(DEBT_OVER_THRESHOLD, CardRejection.DEBT_OVER_THRESHOLD),
            Map.entry(OVERDUE_BOOK, CardRejection.OVERDUE_BOOK),
            Map.entry(COPY_ALREADY_BORROWED, CardRejection.COPY_ALREADY_BORROWED),
            Map.entry(BALANCE_LIMIT_EXCEEDED, CardRejection.BALANCE_LIMIT_EXCEEDED),
            Map.entry(WRONG_DATA, CardRejection.INVALID_DATA),
            Map.entry(NOT_ENOUGH_MEMORY, CardRejection.NOT_ENOUGH_MEMORY),
            Map.entry(INCORRECT_P1P2, CardRejection.INVALID_P1P2),
            Map.entry(REFERENCED_DATA_NOT_FOUND, CardRejection.DATA_NOT_FOUND),
            Map.entry(FILE_OR_APPLET_NOT_FOUND, CardRejection.APPLET_NOT_FOUND),
            Map.entry(WRONG_LENGTH, CardRejection.WRONG_LENGTH),
            Map.entry(INS_NOT_SUPPORTED, CardRejection.INS_NOT_SUPPORTED),
            Map.entry(CLA_NOT_SUPPORTED, CardRejection.CLA_NOT_SUPPORTED),
            Map.entry(UNKNOWN_ERROR, CardRejection.CARD_INTERNAL_ERROR));

    private StatusWordMapper() {
    }

    public static CardRejection classify(int sw) {
        if (isWrongSecret(sw)) {
            return CardRejection.WRONG_SECRET;
        }
        return EXACT.getOrDefault(sw, CardRejection.UNRECOGNIZED);
    }

    /** Returns the response if SW = 9000, otherwise throws {@link CardCommandException}. */
    public static ResponseApdu requireSuccess(String command, ResponseApdu response) {
        if (response.sw() != SUCCESS) {
            throw new CardCommandException(command, response.sw(), classify(response.sw()));
        }
        return response;
    }
}
