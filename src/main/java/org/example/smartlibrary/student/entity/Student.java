package org.example.smartlibrary.student.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.example.smartlibrary.common.persistence.BaseEntity;
import org.hibernate.annotations.DynamicUpdate;

import java.time.LocalDate;

/**
 * Reader profile. Independent from the login account: {@code userId} is null until an account is
 * linked, and it is only ever set through {@code StudentRepository.linkUser} (an atomic conditional
 * UPDATE), never via a setter.
 *
 * <p>{@link DynamicUpdate}: two admins patching different fields at the same time must not
 * overwrite each other's change with stale values for the untouched columns.
 */
@Getter
@Entity
@DynamicUpdate
@Table(name = "students")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Student extends BaseEntity {

    @Column(name = "user_id", insertable = false, updatable = false)
    private Long userId;

    @Column(name = "student_code", nullable = false, length = 12, updatable = false)
    private String studentCode;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "class_department", length = 120)
    private String classDepartment;

    @Column(name = "avatar_url", length = 512)
    private String avatarUrl;

    public static Student create(String studentCode, String fullName, LocalDate dateOfBirth,
                                 String classDepartment, String avatarUrl) {
        Student student = new Student();
        student.studentCode = studentCode;
        student.fullName = fullName;
        student.dateOfBirth = dateOfBirth;
        student.classDepartment = classDepartment;
        student.avatarUrl = avatarUrl;
        return student;
    }

    /** Partial update: a null argument means "leave unchanged". Student code and account link are not editable here. */
    public void updateProfile(String fullName, LocalDate dateOfBirth, String classDepartment, String avatarUrl) {
        if (fullName != null) {
            this.fullName = fullName;
        }
        if (dateOfBirth != null) {
            this.dateOfBirth = dateOfBirth;
        }
        if (classDepartment != null) {
            this.classDepartment = classDepartment;
        }
        if (avatarUrl != null) {
            this.avatarUrl = avatarUrl;
        }
    }
}
