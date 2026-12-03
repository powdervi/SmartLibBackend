package org.example.smartlibrary.card.service;

import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.card.dto.CardOperationResponse;
import org.example.smartlibrary.card.dto.CardResponse;
import org.example.smartlibrary.card.dto.CardSearchCriteria;
import org.example.smartlibrary.card.entity.Card;
import org.example.smartlibrary.card.mapper.CardMapper;
import org.example.smartlibrary.card.repository.CardOperationRepository;
import org.example.smartlibrary.card.repository.CardRepository;
import org.example.smartlibrary.card.repository.CardSpecifications;
import org.example.smartlibrary.common.paging.SortWhitelist;
import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.security.CurrentUser;
import org.example.smartlibrary.student.service.StudentService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/**
 * Read-only access to card metadata and the operation journal, with ownership checks:
 * an ADMIN sees every card, a STUDENT only the cards of their own profile.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CardQueryService {

    public static final Set<String> CARD_SORTABLE = Set.of("createdAt", "issuedAt", "expiresOn", "cardUid");
    public static final Set<String> OPERATION_SORTABLE = Set.of("createdAt", "completedAt");

    private final CardRepository cardRepository;
    private final CardOperationRepository operationRepository;
    private final StudentService studentService;
    private final CardMapper cardMapper;

    public Page<CardResponse> search(CardSearchCriteria criteria, Pageable pageable) {
        SortWhitelist.require(pageable, CARD_SORTABLE);
        return cardRepository.findAll(CardSpecifications.matching(criteria), pageable).map(cardMapper::toResponse);
    }

    public CardResponse get(Long cardId, CurrentUser currentUser) {
        return cardMapper.toResponse(findAccessibleCard(cardId, currentUser));
    }

    public List<CardResponse> listByStudent(Long studentId, CurrentUser currentUser) {
        if (currentUser.isAdmin()) {
            studentService.requireExists(studentId);
        } else {
            requireOwnStudent(studentId, currentUser);
        }
        return cardRepository.findByStudentId(studentId, Sort.by(Sort.Direction.DESC, "createdAt")).stream()
                .map(cardMapper::toResponse)
                .toList();
    }

    public Page<CardOperationResponse> listOperations(Long cardId, CurrentUser currentUser, Pageable pageable) {
        SortWhitelist.require(pageable, OPERATION_SORTABLE);
        findAccessibleCard(cardId, currentUser);
        return operationRepository.findByCardId(cardId, pageable).map(cardMapper::toResponse);
    }

    private Card findAccessibleCard(Long cardId, CurrentUser currentUser) {
        Card card = cardRepository.findById(cardId)
                .orElseThrow(() -> new BusinessException(ErrorCode.CARD_NOT_FOUND));
        if (!currentUser.isAdmin()) {
            requireOwnStudent(card.getStudentId(), currentUser);
        }
        return card;
    }

    private void requireOwnStudent(Long studentId, CurrentUser currentUser) {
        Long ownStudentId = studentService.findStudentIdOfUser(currentUser.userId())
                .orElseThrow(() -> new BusinessException(ErrorCode.ACCESS_DENIED));
        if (!ownStudentId.equals(studentId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
    }
}
