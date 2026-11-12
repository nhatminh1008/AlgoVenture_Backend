package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;
import lombok.Value;

@Value
public class ApiErrorResponse {
  String message;
  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  Map<String, String> errors;
}
