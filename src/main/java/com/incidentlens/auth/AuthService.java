package com.incidentlens.auth;

import com.incidentlens.auth.dto.RegisterRequest;
import com.incidentlens.auth.dto.UserResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {

    // Spring Boot automatically injects these dependencies
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    // @Transactional ensures that if the database crashes halfway through this method,
    // the whole operation is rolled back safely.
    @Transactional
    public UserResponse registerUser(RegisterRequest request) {
        
        // 1. Check if email already exists
        if (userRepository.existsByEmail(request.email())) {
            throw new IllegalArgumentException("Email is already registered");
        }

        // 2. Hash the password
        String hashed = passwordEncoder.encode(request.password());

        // 3. Create the User Entity
        User newUser = new User(
            UUID.randomUUID(), 
            request.email(), 
            hashed, 
            request.displayName()
        );

        // 4. Save to database
        User savedUser = userRepository.save(newUser);

        // 5. Return safe DTO
        return UserResponse.fromEntity(savedUser);
    }
}
