package org.example.smartlibrary.card.repository;

import jakarta.persistence.criteria.Predicate;
import org.example.smartlibrary.card.dto.CardSearchCriteria;
import org.example.smartlibrary.card.entity.Card;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class CardSpecifications {

    private CardSpecifications() {
    }

    public static Specification<Card> matching(CardSearchCriteria criteria) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (criteria.studentId() != null) {
                predicates.add(cb.equal(root.get("studentId"), criteria.studentId()));
            }
            if (StringUtils.hasText(criteria.cardUid())) {
                predicates.add(cb.equal(root.get("cardUid"), criteria.cardUid().trim().toUpperCase(Locale.ROOT)));
            }
            if (criteria.issuanceStatus() != null) {
                predicates.add(cb.equal(root.get("issuanceStatus"), criteria.issuanceStatus()));
            }
            if (criteria.managementStatus() != null) {
                predicates.add(cb.equal(root.get("managementStatus"), criteria.managementStatus()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
