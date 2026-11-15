package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class CsrfTokenResponse {
    String token;
    String headerName;
}
