package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Public response model. Password hashes and persistence entities are never serialized.
 */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AccountResponse {
    private String id;
    private String email;
    private String username;
    private String name;
    private String role;
    private String status;
    private String joined;
    private LocalDate dateOfBirth;
    private String phone;
    private String address;
    @Setter
    private String displayName;
    @JsonIgnore
    private long authVersion;

    // Compatibility accessors while service code is migrated away from Java records.
    public String id() {
        return id;
    }

    public String email() {
        return email;
    }

    public String name() {
        return name;
    }

    public String role() {
        return role;
    }

    public String status() {
        return status;
    }

    public String joined() {
        return joined;
    }
}
