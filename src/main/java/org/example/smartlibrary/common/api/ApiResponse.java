package org.example.smartlibrary.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.data.domain.Page;

import java.util.List;

/**
 * Envelope for every JSON body returned by the API.
 * Success: {@code data} (+ {@code page} for paged lists). Failure: {@code error}.
 * The HTTP status code always reflects the outcome; the envelope never replaces it.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(T data, PageMeta page, ApiError error) {

    public static <T> ApiResponse<T> of(T data) {
        return new ApiResponse<>(data, null, null);
    }

    public static <T> ApiResponse<List<T>> of(Page<T> page) {
        return new ApiResponse<>(page.getContent(), PageMeta.from(page), null);
    }

    public static ApiResponse<Void> failure(ApiError error) {
        return new ApiResponse<>(null, null, error);
    }
}
