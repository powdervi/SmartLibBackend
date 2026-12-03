package org.example.smartlibrary.user.mapper;

import org.example.smartlibrary.user.dto.UserResponse;
import org.example.smartlibrary.user.entity.User;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface UserMapper {

    UserResponse toResponse(User user, Long studentId);
}
