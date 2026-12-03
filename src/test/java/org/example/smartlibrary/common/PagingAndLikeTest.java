package org.example.smartlibrary.common;

import org.example.smartlibrary.common.paging.SortWhitelist;
import org.example.smartlibrary.common.persistence.LikePatterns;
import org.example.smartlibrary.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PagingAndLikeTest {

    @Test
    void likePatterns_escapeUserWildcards() {
        assertThat(LikePatterns.contains("50%_off\\")).isEqualTo("%50\\%\\_off\\\\%");
        assertThat(LikePatterns.startsWith("B21")).isEqualTo("B21%");
    }

    @Test
    void sortWhitelist_acceptsAllowedAndRejectsOthers() {
        var allowed = Set.of("fullName", "createdAt");

        assertThat(SortWhitelist.require(PageRequest.of(0, 10, Sort.by("fullName")), allowed)).isNotNull();
        assertThatThrownBy(() -> SortWhitelist.require(PageRequest.of(0, 10, Sort.by("fullName", "userId")), allowed))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("userId");
    }
}
