package org.example.smartlibrary.cardgateway.dto;

import org.example.smartlibrary.cardgateway.codec.ChipState;

import java.time.Instant;

/** VERIFY_PIN answered 9000; tries/state come from a GET_STATUS read right after it, in the same exclusive unit. */
public record VerifyPinResponse(boolean verified, String cardUid, ChipState appletState, int pinTriesLeft,
                                Instant verifiedAt) {
}
