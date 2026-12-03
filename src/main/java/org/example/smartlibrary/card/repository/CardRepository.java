package org.example.smartlibrary.card.repository;

import org.example.smartlibrary.card.entity.Card;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;

public interface CardRepository extends JpaRepository<Card, Long>, JpaSpecificationExecutor<Card> {

    List<Card> findByStudentId(Long studentId, Sort sort);

    Optional<Card> findByCardUid(String cardUid);

    boolean existsByCardUid(String cardUid);

    /** True while the student has a card that is ACTIVE and PENDING, ISSUED or UNKNOWN (generated column). */
    boolean existsByCurrentStudentId(Long studentId);
}
