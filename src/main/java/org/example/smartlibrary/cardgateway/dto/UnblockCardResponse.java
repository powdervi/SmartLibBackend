package org.example.smartlibrary.cardgateway.dto;

import org.example.smartlibrary.cardgateway.codec.ChipState;

import java.time.Instant;

/**
 * UNBLOCK answered 9000: the PIN is the new one with 3 tries. The card ended its PIN session, so
 * {@code pinVerified=false}: call verify-pin with the NEW PIN before profile/photo. State and tries come from a
 * GET_STATUS read right after it (null if that read-back failed). No PUK or PIN in here.
 */
public record UnblockCardResponse(boolean unblocked, long operationId, String cardUid, Long cardId,
                                  ChipState appletState, Integer pinTriesLeft, Integer pukTriesLeft,
                                  boolean pinVerified, Instant unblockedAt) {
}
