package org.example.smartlibrary.user.service;

import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.security.CurrentUser;
import org.example.smartlibrary.student.service.StudentService;
import org.example.smartlibrary.user.dto.CreateUserRequest;
import org.example.smartlibrary.user.dto.UserResponse;
import org.example.smartlibrary.user.entity.User;
import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.entity.UserStatus;
import org.example.smartlibrary.user.mapper.UserMapper;
import org.example.smartlibrary.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.smartlibrary.support.Entities.withId;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    private static final CurrentUser ADMIN = new CurrentUser(1L, UserRole.ADMIN);

    @Mock
    private UserRepository userRepository;
    @Mock
    private StudentService studentService;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService(userRepository, studentService, passwordEncoder, Mappers.getMapper(UserMapper.class));
    }

    @Test
    void createStudentAccount_storesBcryptHashLowercasesUsernameAndLinksProfile() {
        when(userRepository.existsByUsername("student001")).thenReturn(false);
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(inv -> withId(inv.getArgument(0), 10L));

        UserResponse response = userService.createUser(
                new CreateUserRequest("  Student001 ", "secret-pass-1", UserRole.STUDENT, 7L));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getUsername()).isEqualTo("student001");
        assertThat(saved.getValue().getPasswordHash()).isNotEqualTo("secret-pass-1").startsWith("$2");
        assertThat(passwordEncoder.matches("secret-pass-1", saved.getValue().getPasswordHash())).isTrue();
        assertThat(passwordEncoder.matches("wrong-pass", saved.getValue().getPasswordHash())).isFalse();
        assertThat(saved.getValue().getStatus()).isEqualTo(UserStatus.ACTIVE);
        verify(studentService).linkAccount(7L, 10L);
        assertThat(response.id()).isEqualTo(10L);
        assertThat(response.studentId()).isEqualTo(7L);
    }

    @Test
    void createStudentAccount_withoutProfile_isRejectedBeforeAnyWrite() {
        assertError(() -> userService.createUser(new CreateUserRequest("s1", "secret-pass-1", UserRole.STUDENT, null)),
                ErrorCode.STUDENT_ACCOUNT_REQUIRES_PROFILE);
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void createStudentAccount_unknownProfile_isRejectedBeforeInsert() {
        org.mockito.Mockito.doThrow(new BusinessException(ErrorCode.STUDENT_NOT_FOUND)).when(studentService).requireExists(404L);

        assertError(() -> userService.createUser(new CreateUserRequest("s2", "secret-pass-1", UserRole.STUDENT, 404L)),
                ErrorCode.STUDENT_NOT_FOUND);
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void createAdminAccount_withProfile_isRejected() {
        assertError(() -> userService.createUser(new CreateUserRequest("a1", "secret-pass-1", UserRole.ADMIN, 3L)),
                ErrorCode.ADMIN_ACCOUNT_CANNOT_HAVE_PROFILE);
    }

    @Test
    void createAdminAccount_doesNotLinkAnyProfile() {
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(inv -> withId(inv.getArgument(0), 2L));

        userService.createUser(new CreateUserRequest("admin2", "secret-pass-1", UserRole.ADMIN, null));

        verify(studentService, never()).linkAccount(any(), any());
    }

    @Test
    void createUser_existingUsername_isConflict() {
        when(userRepository.existsByUsername("taken")).thenReturn(true);

        assertError(() -> userService.createUser(new CreateUserRequest("taken", "secret-pass-1", UserRole.ADMIN, null)),
                ErrorCode.USERNAME_ALREADY_EXISTS);
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void createUser_uniqueKeyViolationFromConcurrentInsert_isConflict() {
        when(userRepository.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("uq_users_username"));

        assertError(() -> userService.createUser(new CreateUserRequest("race", "secret-pass-1", UserRole.ADMIN, null)),
                ErrorCode.USERNAME_ALREADY_EXISTS);
    }

    @Test
    void createUser_passwordOver72Utf8Bytes_isRejected() {
        String password = "ệ".repeat(25); // 25 characters but 75 bytes in UTF-8

        assertError(() -> userService.createUser(new CreateUserRequest("u1", password, UserRole.ADMIN, null)),
                ErrorCode.PASSWORD_TOO_LONG);
    }

    @Test
    void updateStatus_ownAccount_isRejected() {
        assertError(() -> userService.updateStatus(1L, UserStatus.LOCKED, ADMIN), ErrorCode.CANNOT_CHANGE_OWN_STATUS);
        verify(userRepository, never()).findById(any());
    }

    @Test
    void updateStatus_unknownUser_isNotFound() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertError(() -> userService.updateStatus(99L, UserStatus.LOCKED, ADMIN), ErrorCode.USER_NOT_FOUND);
    }

    @Test
    void updateStatus_changesStatusAndReturnsLinkedStudent() {
        User user = withId(User.create("student001", "hash", UserRole.STUDENT), 5L);
        when(userRepository.findById(5L)).thenReturn(Optional.of(user));
        when(studentService.findStudentIdOfUser(5L)).thenReturn(Optional.of(12L));

        UserResponse response = userService.updateStatus(5L, UserStatus.LOCKED, ADMIN);

        assertThat(user.getStatus()).isEqualTo(UserStatus.LOCKED);
        verify(userRepository).saveAndFlush(user);
        assertThat(response.status()).isEqualTo(UserStatus.LOCKED);
        assertThat(response.studentId()).isEqualTo(12L);
    }

    private static void assertError(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run)
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(expected);
    }
}
