package org.example.smartlibrary.common.paging;

import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.Set;

/**
 * Rejects sort properties that are not explicitly allowed for an endpoint. Without this, an
 * unknown property would surface as a 500 from the persistence layer, and any entity attribute
 * (including ones never meant to be exposed) could be used to order results.
 */
public final class SortWhitelist {

    private SortWhitelist() {
    }

    public static Pageable require(Pageable pageable, Set<String> allowedProperties) {
        for (Sort.Order order : pageable.getSort()) {
            if (!allowedProperties.contains(order.getProperty())) {
                throw new BusinessException(ErrorCode.INVALID_SORT,
                        "Cannot sort by '" + order.getProperty() + "'. Allowed: " + allowedProperties);
            }
        }
        return pageable;
    }
}
