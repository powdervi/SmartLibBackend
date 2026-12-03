package org.example.smartlibrary.student.repository;

import org.example.smartlibrary.common.persistence.LikePatterns;
import org.example.smartlibrary.student.dto.StudentSearchCriteria;
import org.example.smartlibrary.student.entity.Student;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

/** Builds the WHERE clause for the admin student search. All values are bound as parameters. */
public final class StudentSpecifications {

    private StudentSpecifications() {
    }

    public static Specification<Student> matching(StudentSearchCriteria criteria) {
        return (root, query, cb) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (StringUtils.hasText(criteria.keyword())) {
                String keyword = criteria.keyword().trim();
                predicates.add(cb.or(
                        cb.like(root.get("studentCode"), LikePatterns.startsWith(keyword.toUpperCase()), LikePatterns.ESCAPE),
                        cb.like(root.get("fullName"), LikePatterns.contains(keyword), LikePatterns.ESCAPE)));
            }
            if (StringUtils.hasText(criteria.classDepartment())) {
                predicates.add(cb.equal(root.get("classDepartment"), criteria.classDepartment().trim()));
            }
            if (criteria.hasAccount() != null) {
                predicates.add(criteria.hasAccount() ? cb.isNotNull(root.get("userId")) : cb.isNull(root.get("userId")));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
    }
}
