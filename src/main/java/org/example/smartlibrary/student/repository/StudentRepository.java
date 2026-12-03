package org.example.smartlibrary.student.repository;

import org.example.smartlibrary.student.entity.Student;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface StudentRepository extends JpaRepository<Student, Long>, JpaSpecificationExecutor<Student> {

    boolean existsByStudentCode(String studentCode);

    Optional<Student> findByUserId(Long userId);

    @Query("select s.id from Student s where s.userId = :userId")
    Optional<Long> findIdByUserId(@Param("userId") Long userId);

    /**
     * Links a profile to an account only if it is still unlinked. Two concurrent requests linking the
     * same profile serialize on the row lock; the second sees user_id NOT NULL and updates 0 rows,
     * so the caller can reject it instead of silently overwriting the first link.
     *
     * @return number of rows updated (1 = linked, 0 = already linked or missing)
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Student s set s.userId = :userId where s.id = :studentId and s.userId is null")
    int linkUser(@Param("studentId") Long studentId, @Param("userId") Long userId);
}
