package org.example.smartlibrary.card.repository;

import org.example.smartlibrary.card.entity.CardOperation;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CardOperationRepository extends JpaRepository<CardOperation, Long> {

    Page<CardOperation> findByCardId(Long cardId, Pageable pageable);
}
