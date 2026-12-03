package org.example.smartlibrary.student.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

import java.time.LocalDate;

public record CreateStudentRequest(
        @NotBlank
        @Pattern(regexp = "^[A-Za-z0-9]{4,12}$", message = "must be 4-12 letters or digits")
        String studentCode,

        @NotBlank
        @Size(max = 150)
        String fullName,

        @Past
        LocalDate dateOfBirth,

        @Size(max = 120)
        String classDepartment,

        @URL
        @Size(max = 512)
        String avatarUrl
) {
}
