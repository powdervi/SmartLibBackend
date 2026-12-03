package org.example.smartlibrary.card.issue;

import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;
import org.example.smartlibrary.card.entity.CardOperationStatus;
import org.example.smartlibrary.card.entity.CardOperationType;
import org.example.smartlibrary.cardgateway.service.CardGateway;
import org.example.smartlibrary.cardgateway.session.CardSessionManager;
import org.example.smartlibrary.cardgateway.session.CardSessionProperties;
import org.example.smartlibrary.cardgateway.transport.PcscProperties;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.example.smartlibrary.support.Entities;
import org.example.smartlibrary.support.FakeApduTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DB ↔ card transaction boundaries with a mocked journal: a DB failure is never turned into "the card was rolled
 * back", and ISSUE_CARD is never sent unless IN_FLIGHT was committed first.
 */
class CardIssueServiceTest {

    private static final String UID = "A1B2C3D4E5F60718";
    private static final String BLANK = "00 03 05 0000000000000000 9000";
    private static final long OP = 11;
    private static final long ACTOR = 3;
    private static final long STUDENT = 5;

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC);
    private final LocalDate expiry = LocalDate.of(2030, 12, 31);
    private final FakeApduTransport transport = new FakeApduTransport();
    private final CardSessionManager sessions = new CardSessionManager(transport,
            new CardSessionProperties(Duration.ofMinutes(2)),
            new PcscProperties(true, "Fake Reader", Duration.ofSeconds(1), Duration.ofMillis(50)), clock);
    private final IssueJournal journal = mock(IssueJournal.class);
    private final StudentRepository students = mock(StudentRepository.class);
    private final CardIssueProperties properties = new CardIssueProperties(Duration.ofMinutes(10), 10);
    private final PukEscrow escrow = new PukEscrow(properties, clock);
    private final CardIssueService service = new CardIssueService(journal, sessions, new CardGateway(), students,
            new PukGenerator(), escrow, properties, clock);

    private String sessionId;

    @BeforeEach
    void setUp() {
        sessionId = sessions.open("admin");
        when(students.findById(STUDENT)).thenReturn(Optional.of(
                Entities.withId(Student.create("SV0001", "Nguyễn Văn An", null, "CNTT", null), STUDENT)));
        when(journal.findByKey(anyString())).thenReturn(Optional.empty());
        when(journal.studentHasCurrentCard(STUDENT)).thenReturn(false);
        when(journal.prepare(anyString(), anyLong(), anyLong(), any())).thenReturn(view(CardOperationStatus.PREPARED));
    }

    @Test
    void journalFailureAfter9000_isReportedUnknown_notFailed_andThePukIsKeptForReconciliation() {
        transport.respond(BLANK).respond(BLANK).respond("9000").respond("01 03 05 " + UID + " 9000");
        when(journal.succeed(anyLong(), any())).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.issue(request(), ACTOR, "admin"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CARD_OPERATION_UNKNOWN);

        InOrder order = inOrder(journal);
        order.verify(journal).prepare(anyString(), anyLong(), anyLong(), any());
        order.verify(journal).markInFlight(OP);
        order.verify(journal).succeed(anyLong(), any());
        verify(journal, never()).failNotSent(anyLong(), anyString());
        verify(journal, never()).failRejected(anyLong(), anyString(), anyString());
        assertThat(transport.sentHex()).filteredOn(hex -> hex.startsWith("80010000")).hasSize(1);
        assertThat(escrow.peek(OP, ACTOR)).isPresent();
    }

    @Test
    void journalFailureBeforeSend_meansIssueIsNeverTransmitted() {
        transport.respond(BLANK).respond(BLANK);
        org.mockito.Mockito.doThrow(new IllegalStateException("db down")).when(journal).markInFlight(OP);

        assertThatThrownBy(() -> service.issue(request(), ACTOR, "admin"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(transport.sentHex()).noneMatch(hex -> hex.startsWith("80010000"));
        verify(journal).failNotSent(anyLong(), anyString());
        assertThat(escrow.peek(OP, ACTOR)).isEmpty();
    }

    @Test
    void pinArrayIsWipedAfterTheRequest() {
        transport.respond(BLANK).respond(BLANK).respond("9000").respond("01 03 05 " + UID + " 9000");
        when(journal.succeed(anyLong(), any())).thenReturn(issued());
        IssueCardRequest request = request();

        IssueCardResponse response = service.issue(request, ACTOR, "admin");

        assertThat(response.puk()).matches("^[0-9]{8}$");
        assertThat(response.pukDelivery()).isEqualTo(IssueCardResponse.PukDelivery.FIRST);
        assertThat(request.pin()).containsOnly('\0');
        assertThat(response.toString()).doesNotContain(response.puk());
    }

    private IssueCardRequest request() {
        return new IssueCardRequest("key-unit-000001", sessionId, STUDENT, "1234".toCharArray(), expiry);
    }

    private IssueJournal.View view(CardOperationStatus status) {
        return new IssueJournal.View(OP, "key-unit-000001", CardOperationType.ISSUE_CARD, status, null, null, ACTOR,
                21, UID, STUDENT, expiry, CardIssuanceStatus.PENDING, CardManagementStatus.ACTIVE, null);
    }

    private IssueJournal.View issued() {
        return new IssueJournal.View(OP, "key-unit-000001", CardOperationType.ISSUE_CARD,
                CardOperationStatus.SUCCEEDED, "9000", null, ACTOR, 21, UID, STUDENT, expiry,
                CardIssuanceStatus.ISSUED, CardManagementStatus.ACTIVE, clock.instant());
    }
}
