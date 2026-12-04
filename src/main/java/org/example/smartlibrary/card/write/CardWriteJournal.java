package org.example.smartlibrary.card.write;

import org.example.smartlibrary.card.entity.Card;
import org.example.smartlibrary.card.entity.CardOperation;
import org.example.smartlibrary.card.entity.CardOperationType;
import org.example.smartlibrary.card.repository.CardOperationRepository;
import org.example.smartlibrary.card.repository.CardRepository;
import org.example.smartlibrary.cardgateway.codec.ChipStatus;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * {@code card_operations} journal for the M3 chip writes (UNBLOCK, SET_INFO, SET_PHOTO), same state machine as ISSUE:
 * IN_FLIGHT is committed BEFORE the first write APDU is sent, then SUCCEEDED (9000), FAILED (error SW / NOT_SENT) or
 * UNKNOWN (no status word after the command may have reached the card). The key is generated here
 * ({@code <TYPE>:<uuid>}): these endpoints take no client key and are never replayed or retried.
 * Never stores PIN, PUK, profile text or photo bytes: reasons are fixed technical strings.
 */
@Component
public class CardWriteJournal {

    private final CardOperationRepository operations;
    private final CardRepository cards;
    private final StudentRepository students;
    private final TransactionTemplate tx;
    private final Clock clock;

    public CardWriteJournal(CardOperationRepository operations, CardRepository cards, StudentRepository students,
                            PlatformTransactionManager transactionManager, Clock clock) {
        this.operations = operations;
        this.cards = cards;
        this.students = students;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** PREPARED → IN_FLIGHT in one commit; call immediately before the first write APDU. Returns the operation id. */
    public long begin(long cardId, long actorUserId, CardOperationType type) {
        return inTx(() -> {
            CardOperation op = CardOperation.prepare(type.name() + ":" + UUID.randomUUID(), cardId, actorUserId, type);
            op.markInFlight(clock.instant());
            return operations.saveAndFlush(op).getId();
        });
    }

    /** 9000. {@code chip} (may be null) refreshes the card's cached chip status. */
    public void succeed(long operationId, ChipStatus chip) {
        inTx(() -> {
            CardOperation op = operation(operationId);
            Instant now = clock.instant();
            op.succeed("9000", now);
            record(op.getCardId(), chip, now);
            return null;
        });
    }

    /**
     * SET_INFO 9000 and the read-back matched: the operation succeeds and the student's MySQL profile takes the values
     * that were written to the chip, in ONE transaction. Only the fields the request changed are copied.
     */
    public void succeedSetInfo(long operationId, long studentId, String fullName, LocalDate dateOfBirth,
                               String classDepartment) {
        inTx(() -> {
            CardOperation op = operation(operationId);
            op.succeed("9000", clock.instant());
            Student student = students.findById(studentId)
                    .orElseThrow(() -> new IllegalStateException("Student " + studentId + " is missing"));
            student.updateProfile(fullName, dateOfBirth, classDepartment, null);
            return null;
        });
    }

    public void failRejected(long operationId, String swHex, String reason) {
        inTx(() -> {
            operation(operationId).failRejected(swHex, reason, clock.instant());
            return null;
        });
    }

    public void failNotSent(long operationId, String reason) {
        inTx(() -> {
            operation(operationId).failNotSent(reason, clock.instant());
            return null;
        });
    }

    public void markUnknown(long operationId, String reason) {
        inTx(() -> {
            operation(operationId).markUnknown(reason, clock.instant());
            return null;
        });
    }

    private void record(long cardId, ChipStatus chip, Instant now) {
        if (chip == null) {
            return;
        }
        Card card = cards.findById(cardId).orElseThrow(() -> new IllegalStateException("Card " + cardId + " missing"));
        card.recordChipStatus(chip.state().code(), chip.pinTriesLeft(), chip.pukTriesLeft(), now);
    }

    private CardOperation operation(long operationId) {
        return operations.findById(operationId)
                .orElseThrow(() -> new IllegalStateException("Card operation " + operationId + " is missing"));
    }

    private <T> T inTx(Supplier<T> work) {
        return tx.execute(status -> {
            T result = work.get();
            operations.flush();
            return result;
        });
    }
}
