package com.sophium.treeier.mapper;

import com.sophium.treeier.dto.UserDto;
import com.sophium.treeier.entity.User;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface UserMapper {

    UserDto toDto(User user);
}
