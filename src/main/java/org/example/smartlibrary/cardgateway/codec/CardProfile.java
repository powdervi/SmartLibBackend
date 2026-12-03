package org.example.smartlibrary.cardgateway.codec;

import java.time.LocalDate;

/** Profile stored on the chip (Contract 3.2). Personal data: never log instances. */
public record CardProfile(String studentCode, String fullName, LocalDate birthDate,
                          String classDepartment, LocalDate expiryDate) {

    @Override
    public String toString() {
        return "CardProfile[studentCode=" + studentCode + ", ...]";
    }
}
