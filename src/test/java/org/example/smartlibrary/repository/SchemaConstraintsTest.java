package org.example.smartlibrary.repository;

import org.example.smartlibrary.card.entity.Card;
import org.example.smartlibrary.card.repository.CardRepository;
import org.example.smartlibrary.student.entity.Student;
import org.example.smartlibrary.student.repository.StudentRepository;
import org.example.smartlibrary.support.TestSchemaInitializer;
import org.example.smartlibrary.user.entity.User;
import org.example.smartlibrary.user.entity.UserRole;
import org.example.smartlibrary.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guarantees the services rely on are enforced by MySQL itself. These tests pin them down so a
 * schema change that drops one fails loudly.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import(TestSchemaInitializer.class)
class SchemaConstraintsTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StudentRepository studentRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private CardRepository cardRepository;

    @Test
    void studentCode_isUnique() {
        studentRepository.saveAndFlush(Student.create("SC0001", "A", null, null, null));

        assertThatThrownBy(() -> studentRepository.saveAndFlush(Student.create("SC0001", "B", null, null, null)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void username_isUniqueCaseInsensitively() {
        userRepository.saveAndFlush(User.create("sc-user", "h", UserRole.ADMIN));

        assertThatThrownBy(() -> userRepository.saveAndFlush(User.create("SC-USER", "h", UserRole.ADMIN)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void oneAccount_canOwnAtMostOneProfile() {
        User user = userRepository.saveAndFlush(User.create("sc-owner", "h", UserRole.STUDENT));
        Student first = studentRepository.saveAndFlush(Student.create("SC0002", "A", null, null, null));
        Student second = studentRepository.saveAndFlush(Student.create("SC0003", "B", null, null, null));

        assertThat(studentRepository.linkUser(first.getId(), user.getId())).isEqualTo(1);
        assertThatThrownBy(() -> studentRepository.linkUser(second.getId(), user.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void linkUser_neverOverwritesAnExistingLink() {
        User a = userRepository.saveAndFlush(User.create("sc-a", "h", UserRole.STUDENT));
        User b = userRepository.saveAndFlush(User.create("sc-b", "h", UserRole.STUDENT));
        Student student = studentRepository.saveAndFlush(Student.create("SC0004", "A", null, null, null));

        assertThat(studentRepository.linkUser(student.getId(), a.getId())).isEqualTo(1);
        assertThat(studentRepository.linkUser(student.getId(), b.getId())).isZero();
        assertThat(studentRepository.findIdByUserId(a.getId())).contains(student.getId());
    }

    @Test
    void studentCanHaveOnlyOneCurrentCard_butAnyNumberOfHistoricalCards() {
        long studentId = studentRepository.saveAndFlush(Student.create("SC0005", "A", null, null, null)).getId();
        insertCard(studentId, "C000000000000001", "ISSUED", "REPLACED");
        insertCard(studentId, "C000000000000002", "ISSUED", "REVOKED");
        insertCard(studentId, "C000000000000003", "FAILED", "ACTIVE");
        insertCard(studentId, "C000000000000004", "ISSUED", "ACTIVE");

        assertThatThrownBy(() -> insertCard(studentId, "C000000000000005", "PENDING", "ACTIVE"))
                .isInstanceOf(DuplicateKeyException.class);

        List<Card> cards = cardRepository.findByStudentId(studentId, Sort.by("cardUid"));
        assertThat(cards).hasSize(4);
        assertThat(cards).filteredOn(Card::isCurrent).extracting(Card::getCardUid).containsExactly("C000000000000004");
    }

    @Test
    void cardUid_mustBe16UpperCaseHex() {
        long studentId = studentRepository.saveAndFlush(Student.create("SC0006", "A", null, null, null)).getId();

        assertThatThrownBy(() -> insertCard(studentId, "c000000000000001", "PENDING", "ACTIVE"))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> insertCard(studentId, "C00000000000000G", "PENDING", "ACTIVE"))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void card_mustReferenceAnExistingStudent() {
        assertThatThrownBy(() -> insertCard(987654321L, "D000000000000001", "PENDING", "ACTIVE"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void cardStatuses_areRestrictedByCheckConstraints() {
        long studentId = studentRepository.saveAndFlush(Student.create("SC0007", "A", null, null, null)).getId();

        assertThatThrownBy(() -> insertCard(studentId, "E000000000000001", "DONE", "ACTIVE"))
                .isInstanceOf(DataAccessException.class);
    }

    private void insertCard(long studentId, String uid, String issuance, String management) {
        jdbc.update("INSERT INTO cards (student_id, card_uid, issuance_status, management_status) VALUES (?, ?, ?, ?)",
                studentId, uid, issuance, management);
    }
}
