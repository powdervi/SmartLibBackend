package org.example.smartlibrary.student.mapper;

import org.example.smartlibrary.student.dto.StudentResponse;
import org.example.smartlibrary.student.entity.Student;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface StudentMapper {

    StudentResponse toResponse(Student student);
}
