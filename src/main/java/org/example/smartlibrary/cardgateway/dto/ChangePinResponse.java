package org.example.smartlibrary.cardgateway.dto;

import org.example.smartlibrary.cardgateway.codec.ChipState;

import java.time.Instant;

/**
 * CHANGE_PIN answered 9000. {@code appletState}/{@code pinTriesLeft} come from a GET_STATUS read right after it in the
 * same exclusive unit; both are null if that read-back failed (the PIN IS changed either way). The session stays
 * PIN-verified (the applet re-verifies with the new PIN), so GET_INFO works without a new VERIFY. No PIN in here.
 */
public record ChangePinResponse(boolean changed, String cardUid, Long cardId, ChipState appletState,
                                Integer pinTriesLeft, boolean pinVerified, Instant changedAt) {
}
