package org.example.smartlibrary.cardgateway.dto;

import jakarta.validation.constraints.NotNull;
import org.example.smartlibrary.common.validation.SecretDigits;

/**
 * {@code {"oldPin":"1234","newPin":"5678"}}: the card PIN (4–6 digits), not the Android login password. Held as
 * {@code char[]} so both can be wiped after the APDU is sent; never logged, stored or echoed (toString is redacted).
 * "newPin must differ from oldPin" is checked by the service, before any APDU.
 */
public record ChangePinRequest(@NotNull @SecretDigits(min = 4, max = 6) char[] oldPin,
                               @NotNull @SecretDigits(min = 4, max = 6) char[] newPin) {

    @Override
    public String toString() {
        return "ChangePinRequest[oldPin=***, newPin=***]";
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
