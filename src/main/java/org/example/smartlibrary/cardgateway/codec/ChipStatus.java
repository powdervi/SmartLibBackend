package org.example.smartlibrary.cardgateway.codec;

/** Decoded GET_STATUS response. {@code cardUid} is 16 upper-case hex chars (all zeros on a blank card). */
public record ChipStatus(ChipState state, int pinTriesLeft, int pukTriesLeft, String cardUid) {
}
