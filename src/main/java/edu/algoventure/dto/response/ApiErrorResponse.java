package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Value;

@Value
@AllArgsConstructor
public class ApiErrorResponse {
    String message;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    Map<String, String> errors;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    String code;

    public ApiErrorResponse(String message, Map<String, String> errors) {
        this(message, errors, null);
    }
}
