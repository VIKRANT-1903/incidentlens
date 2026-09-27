package com.incidentlens.auth;

import com.incidentlens.auth.dto.RegisterRequest;
import com.incidentlens.auth.dto.UserResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController // Tells Spring this class handles HTTP REST API requests
@RequestMapping("/api/v1/auth") // Base URL for all endpoints in this controller
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register") // Maps to POST /api/v1/auth/register
    @ResponseStatus(HttpStatus.CREATED) // Returns 201 Created instead of standard 200 OK
    public UserResponse register(@Valid @RequestBody RegisterRequest request) {
        
        // The controller simply hands the validated request to the Service,
        // and then returns whatever the Service gives back.
        return authService.registerUser(request);
    }
}
