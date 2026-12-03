package org.example.smartlibrary.support;

import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.example.smartlibrary.user.entity.User;
import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.entity.UserStatus;
import org.example.smartlibrary.user.repository.UserRepository;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Objects;

/** Builders for test fixtures. Cards/operations are inserted with SQL because the app has no write API for them yet. */
@TestComponent
public class TestData {

    public static final String PASSWORD = "Correct-Horse-1";

    private final UserRepository userRepository;
    private final StudentRepository studentRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;

    public TestData(UserRepository userRepository, StudentRepository studentRepository,
                    PasswordEncoder passwordEncoder, JdbcTemplate jdbc) {
        this.userRepository = userRepository;
        this.studentRepository = studentRepository;
        this.passwordEncoder = passwordEncoder;
        this.jdbc = jdbc;
    }

    public User admin(String username) {
        return user(username, UserRole.ADMIN, UserStatus.ACTIVE);
    }

    public User user(String username, UserRole role, UserStatus status) {
        User user = User.create(username, passwordEncoder.encode(PASSWORD), role);
        user.changeStatus(status);
        return userRepository.saveAndFlush(user);
    }

    public Student student(String code, String fullName) {
        return studentRepository.saveAndFlush(Student.create(code, fullName, java.time.LocalDate.of(2004, 12, 3), "CNTT-K65", null));
    }

    /** A STUDENT account linked to a new profile. Returns the profile (reloaded, with userId). */
    public Student studentWithAccount(String code, String username) {
        Student student = student(code, "Student " + code);
        User user = user(username, UserRole.STUDENT, UserStatus.ACTIVE);
        studentRepository.linkUser(student.getId(), user.getId());
        return studentRepository.findById(student.getId()).orElseThrow();
    }

    public long card(long studentId, String cardUid, String issuanceStatus, String managementStatus) {
        return insert("""
                INSERT INTO cards (student_id, card_uid, issuance_status, management_status,
                                   applet_state, pin_tries_left, last_balance_vnd, last_synced_at)
                VALUES (?, ?, ?, ?, 1, 3, 50000, CURRENT_TIMESTAMP(3))""",
                studentId, cardUid, issuanceStatus, managementStatus);
    }

    public long operation(long cardId, long actorUserId, String idempotencyKey, String type, String status) {
        return insert("""
                INSERT INTO card_operations (idempotency_key, card_id, actor_user_id, operation_type, status)
                VALUES (?, ?, ?, ?, ?)""",
                idempotencyKey, cardId, actorUserId, type, status);
    }

    private long insert(String sql, Object... args) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
