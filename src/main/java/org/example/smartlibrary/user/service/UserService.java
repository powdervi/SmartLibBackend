package org.example.smartlibrary.user.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Administration of Android login accounts. */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    /** BCrypt only uses the first 72 bytes; longer input would be silently truncated or rejected. */
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository userRepository;
    private final StudentService studentService;
    private final PasswordEncoder passwordEncoder;
    private final UserMapper userMapper;

    /**
     * Creates an account. A STUDENT account is created together with its link to an existing
     * student profile, in one transaction: if the profile is already linked, nothing is saved.
     */
    @Transactional
    public UserResponse createUser(CreateUserRequest request) {
        validateRoleAndProfile(request.role(), request.studentId());
        validatePasswordLength(request.password());

        // MySQL compares usernames case-insensitively (utf8mb4_0900_ai_ci); storing them lower-case
        // keeps what the API returns consistent with what the unique key enforces.
        String username = request.username().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByUsername(username)) {
            throw new BusinessException(ErrorCode.USERNAME_ALREADY_EXISTS);
        }

        if (request.role() == UserRole.STUDENT) {
            studentService.requireExists(request.studentId());
        }

        User user = User.create(username, passwordEncoder.encode(request.password()), request.role());
        try {
            user = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            // Concurrent creation of the same username: uq_users_username is the real guarantee.
            throw new BusinessException(ErrorCode.USERNAME_ALREADY_EXISTS);
        }

        if (request.role() == UserRole.STUDENT) {
            studentService.linkAccount(request.studentId(), user.getId());
        }
        log.info("Created {} account id={} username={}", user.getRole(), user.getId(), user.getUsername());
        return userMapper.toResponse(user, request.studentId());
    }

    /**
     * Locks, disables or re-activates an account. Effective on the account's next request, because
     * HTTP Basic re-authenticates every request against the database.
     */
    @Transactional
    public UserResponse updateStatus(Long userId, UserStatus newStatus, CurrentUser actor) {
        if (userId.equals(actor.userId())) {
            // Prevents an administrator from locking themselves (and possibly the last admin) out.
            throw new BusinessException(ErrorCode.CANNOT_CHANGE_OWN_STATUS);
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        UserStatus previous = user.getStatus();
        user.changeStatus(newStatus);
        userRepository.saveAndFlush(user);
        log.info("Account id={} status {} -> {} by admin id={}", userId, previous, newStatus, actor.userId());
        return userMapper.toResponse(user, studentService.findStudentIdOfUser(userId).orElse(null));
    }

    @Transactional(readOnly = true)
    public boolean adminExists() {
        return userRepository.existsByRole(UserRole.ADMIN);
    }

    private static void validateRoleAndProfile(UserRole role, Long studentId) {
        if (role == UserRole.STUDENT && studentId == null) {
            throw new BusinessException(ErrorCode.STUDENT_ACCOUNT_REQUIRES_PROFILE);
        }
        if (role == UserRole.ADMIN && studentId != null) {
            throw new BusinessException(ErrorCode.ADMIN_ACCOUNT_CANNOT_HAVE_PROFILE);
        }
    }

    private static void validatePasswordLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new BusinessException(ErrorCode.PASSWORD_TOO_LONG);
        }
    }
}
