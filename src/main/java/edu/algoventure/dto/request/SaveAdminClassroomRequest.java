package edu.algoventure.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SaveAdminClassroomRequest extends SaveClassroomRequest {
    @NotBlank
    @Size(max = 36)
    private String instructorId;
}
