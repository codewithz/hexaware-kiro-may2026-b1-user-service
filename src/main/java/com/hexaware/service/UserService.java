package com.hexaware.service;

import com.hexaware.dto.UserRegistrationRequest;
import com.hexaware.dto.UserRegistrationResponse;
import com.hexaware.entity.User;
import com.hexaware.exception.EmailAlreadyExistsException;
import com.hexaware.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


/**
 * Service responsible for user account management operations.
 *
 * <p>Handles user registration, including email uniqueness validation and
 * password hashing before persistence.
 */
@Service
@Slf4j
public class UserService {
    
    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    
    // Constructor Injection
    public UserService(UserRepository userRepository, BCryptPasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder; 
    }
    
    /**
     * Registers a new user account after validating email uniqueness.
     *
     * <p>The supplied password is hashed with BCrypt before being stored.
     * The email address is checked for uniqueness prior to any write; if a
     * user with the same email already exists, the operation is rejected
     * without persisting anything.
     *
     * @param request the registration request containing {@code firstName},
     *                {@code lastName}, {@code email}, and {@code password}
     * @return a {@link UserRegistrationResponse} with the newly created user's
     *         {@code id}, name fields, {@code email}, and {@code createdAt} timestamp
     * @throws EmailAlreadyExistsException if a user with the given email address
     *                                     already exists in the system
     */
    @Transactional
    public UserRegistrationResponse registerUser(UserRegistrationRequest request) {
        log.info("Attempting to register user with email: {}", request.getEmail());
        
        // Check if email already exists
        if (userRepository.existsByEmail(request.getEmail())) {
            log.warn("Registration failed: Email {} already exists", request.getEmail());
            throw new EmailAlreadyExistsException("Email already exists: " + request.getEmail());
        }
        
        // Create new user entity
        User user = new User();
        user.setFirstName(request.getFirstName());
        user.setLastName(request.getLastName());
        user.setEmail(request.getEmail());
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        
        // Save user to database
        User savedUser = userRepository.save(user);
        log.info("User registered successfully with ID: {}", savedUser.getId());
        
        // Convert to response DTO
        return new UserRegistrationResponse(
            savedUser.getId(),
            savedUser.getFirstName(),
            savedUser.getLastName(),
            savedUser.getEmail(),
            savedUser.getCreatedAt()
        );
    }
}