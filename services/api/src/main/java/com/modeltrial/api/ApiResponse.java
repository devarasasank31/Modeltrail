package com.modeltrial.api;

import java.time.Instant;

/**
 * Uniform response envelope for every ModelTrial REST endpoint.
 *
 * <p>Success responses carry {@code data} and {@code meta}; failures carry
 * {@code error}. This keeps the frontend's error handling uniform and makes the
 * OpenAPI contract predictable.</p>
 *
 * @param success whether the request succeeded
 * @param data    payload, present on success
 * @param meta    pagination / timing metadata, present on success when relevant
 * @param error   structured error, present on failure
 */
public record ApiResponse<T>(
        boolean success,
        T data,
        ResponseMeta meta,
        ApiError error
) {

    public record ResponseMeta(Instant timestamp, PageMeta page) {

        public static ResponseMeta now() {
            return new ResponseMeta(Instant.now(), null);
        }

        public static ResponseMeta of(PageMeta page) {
            return new ResponseMeta(Instant.now(), page);
        }
    }

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, ResponseMeta.now(), null);
    }

    public static <T> ApiResponse<T> ok(T data, PageMeta page) {
        return new ApiResponse<>(true, data, ResponseMeta.of(page), null);
    }

    public static <T> ApiResponse<T> failure(ApiError error) {
        return new ApiResponse<>(false, null, null, error);
    }

    /**
     * Cursor-free page metadata returned by list endpoints.
     *
     * @param page    zero-based page index
     * @param size    requested page size
     * @param total   total number of matching records
     * @param hasMore whether more records exist after this page
     */
    public record PageMeta(int page, int size, long total, boolean hasMore) {

        public static PageMeta of(int page, int size, long total) {
            boolean hasMore = (long) (page + 1) * size < total;
            return new PageMeta(page, size, total, hasMore);
        }
    }
}
