package com.orbis.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Consistent RFC 7807-style error body returned by every failing API call. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String type, String title, int status, String code, String correlationId,
                       List<FieldViolation> errors) {
    public record FieldViolation(String field, String message) {}
}
