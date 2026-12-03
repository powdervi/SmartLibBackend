package org.example.smartlibrary.cardgateway.service;

import lombok.extern.slf4j.Slf4j;
import org.example.smartlibrary.cardgateway.apdu.CardCommandException;
import org.example.smartlibrary.cardgateway.apdu.CardRejection;
import org.example.smartlibrary.cardgateway.codec.MalformedCardResponseException;
import org.example.smartlibrary.cardgateway.transport.CardTransportException;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;

import java.util.function.Supplier;

/**
 * Translates card-level failures into API errors for READ-ONLY calls. Write commands must not use this:
 * they need the operation journal to record POSSIBLY_DELIVERED as UNKNOWN.
 */
@Slf4j
public final class CardErrors {

    private CardErrors() {
    }

    public static <T> T translateRead(Supplier<T> call) {
        try {
            return call.get();
        } catch (CardTransportException ex) {
            log.warn("Card transport failure {} ({}): {}", ex.getReason(), ex.getDelivery(), ex.getMessage());
            throw new BusinessException(switch (ex.getReason()) {
                case TRANSPORT_DISABLED, READER_NOT_FOUND -> ErrorCode.CARD_READER_UNAVAILABLE;
                case CARD_NOT_PRESENT -> ErrorCode.CARD_NOT_PRESENT;
                case READER_BUSY -> ErrorCode.CARD_READER_BUSY;
                case TIMEOUT -> ErrorCode.CARD_TIMEOUT;
                case CONNECT_FAILED, IO_ERROR -> ErrorCode.CARD_COMMUNICATION_FAILED;
            });
        } catch (CardCommandException ex) {
            log.warn("{}", ex.getMessage());
            ErrorCode code = ex.getRejection() == CardRejection.APPLET_NOT_FOUND
                    ? ErrorCode.CARD_APPLET_NOT_FOUND : ErrorCode.CARD_COMMAND_REJECTED;
            throw new BusinessException(code, code.getDefaultMessage()
                    + " (" + ex.getCommand() + ", SW=" + String.format("%04X", ex.getSw()) + ")");
        } catch (MalformedCardResponseException ex) {
            log.warn("Malformed card response: {}", ex.getMessage());
            throw new BusinessException(ErrorCode.CARD_RESPONSE_INVALID);
        }
    }
}
