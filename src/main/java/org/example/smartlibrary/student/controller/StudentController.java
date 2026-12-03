package org.example.smartlibrary.student.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.common.api.ApiResponse;
import org.example.smartlibrary.security.AppUserPrincipal;
import org.example.smartlibrary.student.dto.CreateStudentRequest;
import org.example.smartlibrary.student.dto.StudentResponse;
import org.example.smartlibrary.student.dto.StudentSearchCriteria;
import org.example.smartlibrary.student.dto.UpdateStudentRequest;
import org.example.smartlibrary.student.service.StudentService;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** /students/me is STUDENT only; every other endpoint here is ADMIN only (SecurityConfig). */
@RestController
@RequestMapping("/api/v1/students")
@RequiredArgsConstructor
public class StudentController {

    private final StudentService studentService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<StudentResponse> create(@Valid @RequestBody CreateStudentRequest request) {
        return ApiResponse.of(studentService.create(request));
    }

    @GetMapping
    public ApiResponse<List<StudentResponse>> search(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String classDepartment,
            @RequestParam(required = false) Boolean hasAccount,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ApiResponse.of(studentService.search(
                new StudentSearchCriteria(keyword, classDepartment, hasAccount), pageable));
    }

    @GetMapping("/me")
    public ApiResponse<StudentResponse> me(@AuthenticationPrincipal AppUserPrincipal principal) {
        return ApiResponse.of(studentService.getOwnProfile(principal.toCurrentUser()));
    }

    @GetMapping("/{id}")
    public ApiResponse<StudentResponse> get(@PathVariable Long id) {
        return ApiResponse.of(studentService.get(id));
    }

    @PatchMapping("/{id}")
    public ApiResponse<StudentResponse> update(@PathVariable Long id, @Valid @RequestBody UpdateStudentRequest request) {
        return ApiResponse.of(studentService.update(id, request));
    }
}
