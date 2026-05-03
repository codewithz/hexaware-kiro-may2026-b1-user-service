package com.hexaware.controller;

import com.hexaware.dto.UserRegistrationRequest;
import com.hexaware.dto.UserRegistrationResponse;
import com.hexaware.service.UserService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/users")
@Slf4j
public class UserController {
    
    private final UserService userService;
    
    // Constructor Injection
    public UserController(UserService userService) {
        this.userService = userService;
    }
    
    @PostMapping("/register")
    public ResponseEntity<UserRegistrationResponse> registerUser(
            @Valid @RequestBody UserRegistrationRequest request) {
        
        log.info("Received user registration request for email: {}", request.getEmail());
        
        UserRegistrationResponse response = userService.registerUser(request);
        
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}