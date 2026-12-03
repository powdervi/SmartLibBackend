package org.example.smartlibrary.student.service;

import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.security.CurrentUser;
import org.example.smartlibrary.student.dto.CreateStudentRequest;
import org.example.smartlibrary.student.dto.StudentResponse;
import org.example.smartlibrary.student.dto.StudentSearchCriteria;
import org.example.smartlibrary.student.dto.UpdateStudentRequest;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.mapper.StudentMapper;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.example.smartlibrary.user.entity.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.smartlibrary.support.Entities.withId;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StudentServiceTest {

    @Mock
    private StudentRepository studentRepository;

    private StudentService studentService;

    @BeforeEach
    void setUp() {
        studentService = new StudentService(studentRepository, Mappers.getMapper(StudentMapper.class));
    }

    @Test
    void create_normalizesCodeAndTrimsFields() {
        when(studentRepository.saveAndFlush(any(Student.class))).thenAnswer(inv -> withId(inv.getArgument(0), 1L));

        StudentResponse response = studentService.create(new CreateStudentRequest(
                " b21dccn001 ", "  Nguyen Van A ", LocalDate.of(2003, 5, 1), "  ", null));

        assertThat(response.studentCode()).isEqualTo("B21DCCN001");
        assertThat(response.fullName()).isEqualTo("Nguyen Van A");
        assertThat(response.classDepartment()).isNull();
        verify(studentRepository).existsByStudentCode("B21DCCN001");
    }

    @Test
    void create_duplicateCode_isConflictWithoutInsert() {
        when(studentRepository.existsByStudentCode("B21DCCN001")).thenReturn(true);

        assertError(() -> studentService.create(new CreateStudentRequest("B21DCCN001", "A", null, null, null)),
                ErrorCode.STUDENT_CODE_ALREADY_EXISTS);
        verify(studentRepository, never()).saveAndFlush(any());
    }

    @Test
    void create_concurrentDuplicateCaughtByUniqueKey_isConflict() {
        when(studentRepository.saveAndFlush(any(Student.class))).thenThrow(new DataIntegrityViolationException("dup"));

        assertError(() -> studentService.create(new CreateStudentRequest("B21DCCN001", "A", null, null, null)),
                ErrorCode.STUDENT_CODE_ALREADY_EXISTS);
    }

    @Test
    void get_missing_isNotFound() {
        when(studentRepository.findById(5L)).thenReturn(Optional.empty());

        assertError(() -> studentService.get(5L), ErrorCode.STUDENT_NOT_FOUND);
    }

    @Test
    void update_changesOnlyProvidedFields() {
        Student student = withId(Student.create("B21DCCN001", "Old Name", LocalDate.of(2003, 1, 1), "K65", null), 5L);
        when(studentRepository.findById(5L)).thenReturn(Optional.of(student));
        when(studentRepository.saveAndFlush(student)).thenReturn(student);

        StudentResponse response = studentService.update(5L, new UpdateStudentRequest(" New Name ", null, null, null));

        assertThat(response.fullName()).isEqualTo("New Name");
        assertThat(response.dateOfBirth()).isEqualTo(LocalDate.of(2003, 1, 1));
        assertThat(response.classDepartment()).isEqualTo("K65");
        assertThat(response.studentCode()).isEqualTo("B21DCCN001");
    }

    @Test
    void getOwnProfile_accountWithoutProfile_isNotFound() {
        when(studentRepository.findByUserId(9L)).thenReturn(Optional.empty());

        assertError(() -> studentService.getOwnProfile(new CurrentUser(9L, UserRole.STUDENT)),
                ErrorCode.STUDENT_PROFILE_NOT_FOUND);
    }

    @Test
    void linkAccount_missingProfile_isNotFound() {
        when(studentRepository.linkUser(3L, 10L)).thenReturn(0);
        when(studentRepository.existsById(3L)).thenReturn(false);

        assertError(() -> studentService.linkAccount(3L, 10L), ErrorCode.STUDENT_NOT_FOUND);
    }

    @Test
    void linkAccount_profileAlreadyLinked_isConflict() {
        when(studentRepository.existsById(3L)).thenReturn(true);
        when(studentRepository.linkUser(3L, 10L)).thenReturn(0);

        assertError(() -> studentService.linkAccount(3L, 10L), ErrorCode.STUDENT_ALREADY_LINKED);
    }

    @Test
    void search_unknownSortProperty_isRejectedBeforeQuerying() {
        var pageable = PageRequest.of(0, 20, Sort.by("passwordHash"));

        assertError(() -> studentService.search(new StudentSearchCriteria(null, null, null), pageable),
                ErrorCode.INVALID_SORT);
        verify(studentRepository, never()).findAll(any(Specification.class), any(PageRequest.class));
    }

    @Test
    void create_savesEntityWithoutAccountLink() {
        when(studentRepository.saveAndFlush(any(Student.class))).thenAnswer(inv -> inv.getArgument(0));

        studentService.create(new CreateStudentRequest("B21DCCN002", "B", null, null, null));

        ArgumentCaptor<Student> saved = ArgumentCaptor.forClass(Student.class);
        verify(studentRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getUserId()).isNull();
    }

    private static void assertError(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(expected);
    }
}
