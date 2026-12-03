package org.example.smartlibrary.cardgateway.dto;

import jakarta.validation.constraints.NotNull;
import org.example.smartlibrary.common.validation.SecretDigits;

/**
 * {@code {"pin":"1234"}}. Held as {@code char[]} so it can be wiped after the APDU is sent; never logged,
 * never stored, never echoed back (toString is redacted).
 */
public record VerifyPinRequest(@NotNull @SecretDigits(min = 4, max = 6) char[] pin) {

    @Override
    public String toString() {
        return "VerifyPinRequest[pin=***]";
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
