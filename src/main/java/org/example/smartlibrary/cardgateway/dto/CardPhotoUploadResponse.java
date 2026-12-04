package org.example.smartlibrary.cardgateway.dto;

import java.time.Instant;

/**
 * SET_PHOTO: every block answered 9000. {@code verified=true} when GET_PHOTO read the whole image back, byte for
 * byte equal to the upload ({@code sha256} is of the JPEG bytes, hex). No image bytes in here.
 */
public record CardPhotoUploadResponse(boolean stored, long operationId, String cardUid, Long cardId, int sizeBytes,
                                      int blocks, String sha256, boolean verified, Instant storedAt) {
}
