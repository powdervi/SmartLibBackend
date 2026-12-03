package org.example.smartlibrary.cardgateway.dto;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Profile read from the chip by GET_INFO just now ({@code readAt}), after VERIFY_PIN on the same session; never
 * from MySQL. {@code birthDate} is null when the chip holds 00000000. Personal data: not logged.
 */
public record CardProfileResponse(String cardUid, String studentCode, String fullName, LocalDate birthDate,
                                  String classDepartment, LocalDate expiryDate, String source, Instant readAt) {

    public static final String SOURCE_CHIP = "CHIP";

    @Override
    public String toString() {
        return "CardProfileResponse[cardUid=" + cardUid + ", ...]";
    }
}
