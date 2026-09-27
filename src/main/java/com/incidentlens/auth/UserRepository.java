package com.incidentlens.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {
    
    // Returns Optional to force the developer to handle the case where the user doesn't exist
    Optional<User> findByEmail(String email);
    
    // Very fast query just to check if an email is already taken
    boolean existsByEmail(String email);
}
