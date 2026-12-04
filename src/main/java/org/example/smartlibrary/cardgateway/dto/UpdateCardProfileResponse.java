package org.example.smartlibrary.cardgateway.dto;

/**
 * SET_INFO answered 9000. {@code profile} is what GET_INFO read back right after the write ({@code verified=true});
 * if that read failed it is the profile that was written ({@code verified=false}). {@code mysqlSynced}: the student's
 * MySQL row got the same changed fields in the transaction that recorded the operation SUCCEEDED.
 */
public record UpdateCardProfileResponse(boolean updated, long operationId, Long cardId, boolean verified,
                                        boolean mysqlSynced, CardProfileResponse profile) {
}
