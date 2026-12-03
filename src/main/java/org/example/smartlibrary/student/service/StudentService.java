package org.example.smartlibrary.student.service;

import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.common.paging.SortWhitelist;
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
import org.example.smartlibrary.student.repository.StudentSpecifications;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class StudentService {

    public static final Set<String> SORTABLE = Set.of("studentCode", "fullName", "classDepartment", "createdAt");

    private final StudentRepository studentRepository;
    private final StudentMapper studentMapper;

    @Transactional
    public StudentResponse create(CreateStudentRequest request) {
        String studentCode = normalizeCode(request.studentCode());
        if (studentRepository.existsByStudentCode(studentCode)) {
            throw new BusinessException(ErrorCode.STUDENT_CODE_ALREADY_EXISTS);
        }
        Student student = Student.create(studentCode, request.fullName().trim(), request.dateOfBirth(),
                trimToNull(request.classDepartment()), trimToNull(request.avatarUrl()));
        try {
            // The exists-check above gives a clear error in the normal case; the unique key
            // uq_students_student_code is what actually guarantees uniqueness under concurrency.
            return studentMapper.toResponse(studentRepository.saveAndFlush(student));
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException(ErrorCode.STUDENT_CODE_ALREADY_EXISTS);
        }
    }

    @Transactional(readOnly = true)
    public Page<StudentResponse> search(StudentSearchCriteria criteria, Pageable pageable) {
        SortWhitelist.require(pageable, SORTABLE);
        return studentRepository.findAll(StudentSpecifications.matching(criteria), pageable)
                .map(studentMapper::toResponse);
    }

    @Transactional(readOnly = true)
    public StudentResponse get(Long id) {
        return studentMapper.toResponse(findOrThrow(id));
    }

    @Transactional
    public StudentResponse update(Long id, UpdateStudentRequest request) {
        Student student = findOrThrow(id);
        student.updateProfile(trimToNull(request.fullName()), request.dateOfBirth(),
                trimToNull(request.classDepartment()), trimToNull(request.avatarUrl()));
        return studentMapper.toResponse(studentRepository.saveAndFlush(student));
    }

    @Transactional(readOnly = true)
    public StudentResponse getOwnProfile(CurrentUser currentUser) {
        return studentRepository.findByUserId(currentUser.userId())
                .map(studentMapper::toResponse)
                .orElseThrow(() -> new BusinessException(ErrorCode.STUDENT_PROFILE_NOT_FOUND));
    }

    /** Student profile id owned by a login account, if any. Used for ownership checks in other modules. */
    @Transactional(readOnly = true)
    public Optional<Long> findStudentIdOfUser(Long userId) {
        return studentRepository.findIdByUserId(userId);
    }

    @Transactional(readOnly = true)
    public void requireExists(Long id) {
        if (!studentRepository.existsById(id)) {
            throw new BusinessException(ErrorCode.STUDENT_NOT_FOUND);
        }
    }

    /**
     * Atomically links an unlinked profile to an account. Must run inside the caller's transaction so
     * that a rejected link rolls back the account creation as well.
     */
    @Transactional
    public void linkAccount(Long studentId, Long userId) {
        if (studentRepository.linkUser(studentId, userId) == 0) {
            requireExists(studentId);
            throw new BusinessException(ErrorCode.STUDENT_ALREADY_LINKED);
        }
    }

    private Student findOrThrow(Long id) {
        return studentRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.STUDENT_NOT_FOUND));
    }

    private static String normalizeCode(String code) {
        return code.trim().toUpperCase();
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
