package org.example.smartlibrary.integration;

import org.example.smartlibrary.exception.BusinessException;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.example.smartlibrary.support.TestSchemaInitializer;
import org.example.smartlibrary.user.dto.CreateUserRequest;
import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * NOT wrapped in a test transaction: verifies real commit/rollback behaviour and concurrent requests.
 * Creates rows with a unique prefix and deletes them afterwards.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestSchemaInitializer.class)
class UserCreationTransactionTest {

    private static final String PREFIX = "txtest-";

    @Autowired
    private UserService userService;
    @Autowired
    private StudentRepository studentRepository;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<Long> studentIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        studentIds.forEach(id -> jdbc.update("UPDATE students SET user_id = NULL WHERE id = ?", id));
        jdbc.update("DELETE FROM users WHERE username LIKE ?", PREFIX + "%");
        studentIds.forEach(id -> jdbc.update("DELETE FROM students WHERE id = ?", id));
    }

    @Test
    void linkConflict_rollsBackTheNewAccount() {
        Student profile = newProfile("TX0001");
        userService.createUser(new CreateUserRequest(PREFIX + "first", "secret-pass-1", UserRole.STUDENT, profile.getId()));

        assertThatThrownBy(() -> userService.createUser(
                new CreateUserRequest(PREFIX + "second", "secret-pass-1", UserRole.STUDENT, profile.getId())))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.STUDENT_ALREADY_LINKED);

        assertThat(countUsers(PREFIX + "second")).isZero();
    }

    @Test
    void unknownProfile_createsNoAccount() {
        assertThatThrownBy(() -> userService.createUser(
                new CreateUserRequest(PREFIX + "ghost", "secret-pass-1", UserRole.STUDENT, 987654321L)))
                .isInstanceOf(BusinessException.class);

        assertThat(countUsers(PREFIX + "ghost")).isZero();
    }

    /** Race: two admins create different accounts for the same profile at the same moment. */
    @Test
    void concurrentLinksToSameProfile_exactlyOneWins() throws Exception {
        Student profile = newProfile("TX0002");

        List<Object> outcomes = runConcurrently(
                () -> userService.createUser(new CreateUserRequest(PREFIX + "race-a", "secret-pass-1", UserRole.STUDENT, profile.getId())),
                () -> userService.createUser(new CreateUserRequest(PREFIX + "race-b", "secret-pass-1", UserRole.STUDENT, profile.getId())));

        assertThat(outcomes).filteredOn(o -> !(o instanceof Throwable)).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o instanceof BusinessException be
                && be.getErrorCode() == ErrorCode.STUDENT_ALREADY_LINKED).hasSize(1);
        assertThat(countUsers(PREFIX + "race-a") + countUsers(PREFIX + "race-b")).isEqualTo(1);
        Long linkedUser = studentRepository.findById(profile.getId()).orElseThrow().getUserId();
        assertThat(jdbc.queryForObject("SELECT username FROM users WHERE id = ?", String.class, linkedUser))
                .startsWith(PREFIX + "race-");
    }

    /** Race: the same username submitted twice concurrently. */
    @Test
    void concurrentSameUsername_exactlyOneWins() throws Exception {
        List<Object> outcomes = runConcurrently(
                () -> userService.createUser(new CreateUserRequest(PREFIX + "dup", "secret-pass-1", UserRole.ADMIN, null)),
                () -> userService.createUser(new CreateUserRequest(PREFIX + "dup", "secret-pass-1", UserRole.ADMIN, null)));

        assertThat(outcomes).filteredOn(o -> !(o instanceof Throwable)).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o instanceof BusinessException be
                && be.getErrorCode() == ErrorCode.USERNAME_ALREADY_EXISTS).hasSize(1);
        assertThat(countUsers(PREFIX + "dup")).isEqualTo(1);
    }

    private Student newProfile(String code) {
        Student student = studentRepository.saveAndFlush(Student.create(code, "Tx " + code, null, null, null));
        studentIds.add(student.getId());
        return student;
    }

    private int countUsers(String username) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE username = ?", Integer.class, username);
        return count == null ? 0 : count;
    }

    @SafeVarargs
    private static List<Object> runConcurrently(Callable<Object>... tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return task.call();
                    } catch (Exception ex) {
                        return ex;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
