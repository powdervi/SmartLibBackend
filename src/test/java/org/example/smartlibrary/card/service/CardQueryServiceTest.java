package org.example.smartlibrary.card.service;

import org.example.smartlibrary.card.dto.CardResponse;
import org.example.smartlibrary.card.entity.Card;
import org.example.smartlibrary.card.entity.CardIssuanceStatus;
import org.example.smartlibrary.card.entity.CardManagementStatus;
import org.example.smartlibrary.card.mapper.CardMapper;
import org.example.smartlibrary.card.repository.CardOperationRepository;
import org.example.smartlibrary.card.repository.CardRepository;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.security.CurrentUser;
import org.example.smartlibrary.student.service.StudentService;
import org.example.smartlibrary.support.Entities;
import org.example.smartlibrary.user.entity.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CardQueryServiceTest {

    private static final CurrentUser ADMIN = new CurrentUser(1L, UserRole.ADMIN);
    private static final CurrentUser STUDENT = new CurrentUser(20L, UserRole.STUDENT);
    private static final long OWN_STUDENT_ID = 200L;

    @Mock
    private CardRepository cardRepository;
    @Mock
    private CardOperationRepository operationRepository;
    @Mock
    private StudentService studentService;

    private CardQueryService service;

    @BeforeEach
    void setUp() {
        service = new CardQueryService(cardRepository, operationRepository, studentService, Mappers.getMapper(CardMapper.class));
    }

    @Test
    void admin_canReadAnyCard_withoutOwnershipLookup() {
        when(cardRepository.findById(5L)).thenReturn(Optional.of(card(5L, 999L)));

        CardResponse response = service.get(5L, ADMIN);

        assertThat(response.studentId()).isEqualTo(999L);
        assertThat(response.current()).isTrue();
        assertThat(response.synced().balanceVnd()).isEqualTo(50_000L);
        verify(studentService, never()).findStudentIdOfUser(any());
    }

    @Test
    void student_canReadOwnCard() {
        when(cardRepository.findById(5L)).thenReturn(Optional.of(card(5L, OWN_STUDENT_ID)));
        when(studentService.findStudentIdOfUser(20L)).thenReturn(Optional.of(OWN_STUDENT_ID));

        assertThat(service.get(5L, STUDENT).id()).isEqualTo(5L);
    }

    @Test
    void student_cannotReadSomeoneElsesCard() {
        when(cardRepository.findById(5L)).thenReturn(Optional.of(card(5L, 999L)));
        when(studentService.findStudentIdOfUser(20L)).thenReturn(Optional.of(OWN_STUDENT_ID));

        assertError(() -> service.get(5L, STUDENT), ErrorCode.ACCESS_DENIED);
    }

    @Test
    void studentWithoutProfile_isDenied() {
        when(cardRepository.findById(5L)).thenReturn(Optional.of(card(5L, 999L)));
        when(studentService.findStudentIdOfUser(20L)).thenReturn(Optional.empty());

        assertError(() -> service.get(5L, STUDENT), ErrorCode.ACCESS_DENIED);
    }

    @Test
    void missingCard_isNotFound() {
        when(cardRepository.findById(5L)).thenReturn(Optional.empty());

        assertError(() -> service.get(5L, ADMIN), ErrorCode.CARD_NOT_FOUND);
    }

    @Test
    void listByStudent_adminWithUnknownStudent_isNotFound() {
        org.mockito.Mockito.doThrow(new BusinessException(ErrorCode.STUDENT_NOT_FOUND)).when(studentService).requireExists(77L);

        assertError(() -> service.listByStudent(77L, ADMIN), ErrorCode.STUDENT_NOT_FOUND);
    }

    @Test
    void listByStudent_studentAskingForAnotherStudent_isDenied() {
        when(studentService.findStudentIdOfUser(20L)).thenReturn(Optional.of(OWN_STUDENT_ID));

        assertError(() -> service.listByStudent(999L, STUDENT), ErrorCode.ACCESS_DENIED);
        verify(cardRepository, never()).findByStudentId(anyLong(), any());
    }

    @Test
    void listOperations_deniedStudent_neverQueriesOperations() {
        when(cardRepository.findById(5L)).thenReturn(Optional.of(card(5L, 999L)));
        when(studentService.findStudentIdOfUser(20L)).thenReturn(Optional.of(OWN_STUDENT_ID));

        assertError(() -> service.listOperations(5L, STUDENT, PageRequest.of(0, 20)), ErrorCode.ACCESS_DENIED);
        verify(operationRepository, never()).findByCardId(anyLong(), any());
    }

    private static Card card(long id, long studentId) {
        return Entities.instantiate(Card.class, Map.of(
                "id", id,
                "studentId", studentId,
                "cardUid", "0011223344556677",
                "issuanceStatus", CardIssuanceStatus.ISSUED,
                "managementStatus", CardManagementStatus.ACTIVE,
                "currentStudentId", studentId,
                "lastBalanceVnd", 50_000L));
    }

    private static void assertError(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(expected);
    }
}
