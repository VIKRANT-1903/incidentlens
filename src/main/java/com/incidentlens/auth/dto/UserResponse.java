package com.incidentlens.auth.dto;

import com.incidentlens.auth.User;
import java.util.UUID;

// This DTO ensures we NEVER send the passwordHash back to the client.
public record UserResponse(
    UUID id,
    String email,
    String displayName
) {
    // A helper method to easily convert our database Entity into this safe DTO
    public static UserResponse fromEntity(User user) {
        return new UserResponse(
            user.getId(), 
            user.getEmail(), 
            user.getDisplayName()
        );
    }
}
