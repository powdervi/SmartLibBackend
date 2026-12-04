package org.example.smartlibrary.cardgateway.dto;

import jakarta.validation.constraints.NotNull;
import org.example.smartlibrary.common.validation.SecretDigits;

/**
 * {@code {"puk":"12345678","newPin":"5678"}}: PUK (exactly 8 digits) and the new card PIN (4–6 digits). Both are
 * {@code char[]} so they can be wiped; never logged, stored or echoed (toString is redacted).
 */
public record UnblockCardRequest(@NotNull @SecretDigits(min = 8, max = 8) char[] puk,
                                 @NotNull @SecretDigits(min = 4, max = 6) char[] newPin) {

    @Override
    public String toString() {
        return "UnblockCardRequest[puk=***, newPin=***]";
    }

    @Override
    public boolean equals(Object other) {
        return this == other;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(this);
    }
}
