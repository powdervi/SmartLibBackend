package org.example.smartlibrary.student.dto;

import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

import java.time.LocalDate;

/**
 * PATCH body: omitted (null) fields are left unchanged. The student code and the linked account
 * are deliberately absent: the code is the profile's business identifier (and may be written to
 * the card), and account linking has its own workflow.
 */
public record UpdateStudentRequest(
        @Size(max = 150)
        @Pattern(regexp = ".*\\S.*", message = "must not be blank")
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
