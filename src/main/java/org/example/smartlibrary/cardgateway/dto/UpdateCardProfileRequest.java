package org.example.smartlibrary.cardgateway.dto;

import java.time.LocalDate;

/**
 * PATCH body for SET_INFO: only the fields present change; absent/null keeps the value on the chip. studentCode,
 * CardID and expiry are not part of SET_INFO and cannot be changed here. {@code classDepartment: ""} clears it.
 * Limits (checked before any APDU, UTF-8 bytes after Unicode NFC): fullName 1..48, classDepartment 0..32,
 * dateOfBirth 1900-01-01..today. Personal data: toString does not print values.
 */
public record UpdateCardProfileRequest(String fullName, LocalDate dateOfBirth, String classDepartment) {

    @Override
    public String toString() {
        return "UpdateCardProfileRequest[fullName=" + (fullName == null ? "-" : "***")
                + ", dateOfBirth=" + (dateOfBirth == null ? "-" : "***")
                + ", classDepartment=" + (classDepartment == null ? "-" : "***") + "]";
    }
}
