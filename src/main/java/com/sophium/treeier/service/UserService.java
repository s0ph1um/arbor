package com.sophium.treeier.service;

import com.sophium.treeier.dto.UserDto;
import com.sophium.treeier.entity.User;
import com.sophium.treeier.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static com.sophium.treeier.util.AuthUtil.getAuthenticatedUserEmail;
import static com.sophium.treeier.util.AuthUtil.getAuthenticatedUserName;
import static com.sophium.treeier.util.AuthUtil.getAuthenticatedUserPicture;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UserService {

    private final UserRepository userRepository;

    public List<UserDto> getAllUsers() {
        return userRepository.findAll().stream()
            .map(this::toDto)
            .toList();
    }

    public List<UserDto> searchUsers(String query) {
        if (query == null || query.trim().isEmpty()) {
            return getAllUsers();
        }
        return userRepository.searchByEmailOrName(query.trim()).stream()
            .map(this::toDto)
            .toList();
    }

    private UserDto toDto(User entity) {
        return UserDto.builder()
            .id(entity.getId())
            .email(entity.getEmail())
            .name(entity.getName())
            .build();
    }

    /**
     * Returns the user record of the currently authenticated principal, registering it on first use.
     */
    @Transactional
    public User getCurrentUser() {
        String email = getAuthenticatedUserEmail();
        String name = getAuthenticatedUserName();
        String picture = getAuthenticatedUserPicture();

        return userRepository.findByEmail(email)
            .orElseGet(() -> userRepository.save(User.builder()
                .email(email)
                .name(name != null ? name : email)
                .picture(picture != null ? picture : "")
                .createdAt(LocalDateTime.now())
                .build()));
    }
}
