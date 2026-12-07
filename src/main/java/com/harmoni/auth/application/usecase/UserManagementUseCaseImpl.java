package com.harmoni.auth.application.usecase;

import com.harmoni.auth.domain.model.Role;
import com.harmoni.auth.domain.model.User;
import com.harmoni.auth.domain.model.UserRoleKey;
import com.harmoni.auth.web.dto.AssignmentDto;
import com.harmoni.auth.web.dto.UserDto;
import com.harmoni.auth.application.port.in.UserManagementUseCase;
import com.harmoni.auth.application.port.out.PasswordEncoder;
import com.harmoni.auth.infrastructure.persistence.mybatis.repository.RolePermissionRepository;
import com.harmoni.auth.infrastructure.persistence.mybatis.repository.RoleRepository;
import com.harmoni.auth.infrastructure.persistence.mybatis.repository.UserRepository;
import com.harmoni.auth.infrastructure.persistence.mybatis.repository.UserRoleRepository;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;

/**
 * Use case for managing user operations (registration, update, deactivation).
 * This application service orchestrates the user management process by coordinating
 * between the domain repositories and infrastructure ports.
 * Implements the UserManagementUseCase input port.
 */
public class UserManagementUseCaseImpl implements UserManagementUseCase {

    /** Role code of the brand owner; only a system administrator may assign it. */
    private static final String OWNER_ROLE_CODE = "OWN";

    /** Role code of the platform-level administrator. */
    private static final String SYSTEM_ADMIN_ROLE_CODE = "SYS";

    private final UserRepository userRepository;
    private final UserRoleRepository userRoleRepository;
    private final RoleRepository roleRepository;
    private final RolePermissionRepository rolePermissionRepository;
    private final PasswordEncoder passwordEncoder;

    public UserManagementUseCaseImpl(UserRepository userRepository,
                                     UserRoleRepository userRoleRepository,
                                     RoleRepository roleRepository,
                                     RolePermissionRepository rolePermissionRepository,
                                     PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.userRoleRepository = userRoleRepository;
        this.roleRepository = roleRepository;
        this.rolePermissionRepository = rolePermissionRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public int register(UserDto userDto) {
        // Check if username already exists
        if (userRepository.findByUsername(userDto.getUsername()) != null) {
            throw new IllegalArgumentException("Username already exists: " + userDto.getUsername());
        }

        if (userDto.getPassword() == null || userDto.getPassword().isBlank()) {
            throw new IllegalArgumentException("Password is required");
        }

        // Encode password
        userDto.setPassword(passwordEncoder.encode(userDto.getPassword()));

        requireCanAssign(userDto);
        validateAssignments(userDto);

        // Create and save user
        User user = userDto.toUser();
        user.setEnabled(userDto.getEnabled() == null || userDto.getEnabled());
        User savedUser = userRepository.save(user);
        userRoleRepository.replaceAssignments(Long.valueOf(savedUser.getId()),
                toAssignments(savedUser.getId(), userDto));

        return savedUser.getId();
    }

    @Override
    public int deactivate(String username) {
        // Find user by username
        User user = userRepository.findByUsername(username);
        if (user == null) {
            throw new IllegalArgumentException("User not found: " + username);
        }

        // Delete user by ID
        boolean deleted = userRepository.deleteById(Long.valueOf(user.getId()));
        return deleted ? 1 : 0;
    }

    @Override
    public int update(UserDto userDto) {
        // Find existing user by username
        User existingUser = userRepository.findByUsername(userDto.getUsername());
        if (existingUser == null) {
            throw new IllegalArgumentException("User not found: " + userDto.getUsername());
        }

        // Encode a new password, or keep the existing one when the edit payload
        // leaves it blank.
        if (userDto.getPassword() == null || userDto.getPassword().isBlank()) {
            userDto.setPassword(existingUser.getPassword());
        } else {
            userDto.setPassword(passwordEncoder.encode(userDto.getPassword()));
        }

        requireCanAssign(userDto);
        validateAssignments(userDto);

        // Update user, preserving the fields the edit payload does not carry
        User user = userDto.toUser();
        user.setId(existingUser.getId()); // Ensure the ID is set for update
        user.setEnabled(userDto.getEnabled() == null ? existingUser.isEnabled() : userDto.getEnabled());
        user.setUpdatedAt(new java.util.Date());

        User updatedUser = userRepository.save(user);
        userRoleRepository.replaceAssignments(Long.valueOf(updatedUser.getId()),
                toAssignments(updatedUser.getId(), userDto));

        return updatedUser.getId();
    }

    private void requireCanAssign(UserDto userDto) {
        if (userDto.getAssignments() != null) {
            for (AssignmentDto assignment : userDto.getAssignments()) {
                if (assignment.getRoleId() != null) {
                    requireCanAssign(assignment.getRoleId());
                }
            }
            return;
        }
        if (userDto.getRoleIds() != null) {
            for (Long roleId : userDto.getRoleIds()) {
                if (roleId != null) {
                    requireCanAssign(roleId);
                }
            }
        }
    }

    /**
     * Enforces least privilege on the role being assigned, plus the platform rule
     * that only a system administrator may create a Pemilik (OWN) user.
     *
     * @param roleId the role being assigned
     */
    private void requireCanAssign(Long roleId) {
        RbacGuard.requireCanAssign(rolePermissionRepository.findPermissionsByRoleId(roleId));
        Role role = roleRepository.findById(roleId);
        if (role == null || role.getCode() == null) {
            return;
        }
        if (OWNER_ROLE_CODE.equalsIgnoreCase(role.getCode())
                && !RbacGuard.hasRoleCode(SYSTEM_ADMIN_ROLE_CODE)) {
            throw new AccessDeniedException(
                    "Only a system administrator can create a Pemilik user");
        }
        if (SYSTEM_ADMIN_ROLE_CODE.equalsIgnoreCase(role.getCode())
                && !RbacGuard.hasRoleCode(SYSTEM_ADMIN_ROLE_CODE)) {
            throw new AccessDeniedException(
                    "Only a system administrator can assign the System Administrator role");
        }
    }

    private List<UserRoleKey> toAssignments(Integer userId, UserDto userDto) {
        if (userDto.getAssignments() != null) {
            return userDto.getAssignments().stream()
                    .map(assignment -> requireScopedId(assignment).toKey(Long.valueOf(userId)))
                    .toList();
        }
        if (userDto.getRoleIds() != null) {
            return userDto.getRoleIds().stream()
                    .map(roleId -> new UserRoleKey()
                            .setUserId(Long.valueOf(userId))
                            .setRoleId(roleId)
                            .setScopeType("STORE")
                            .setScopeId(0L))
                    .toList();
        }
        return List.of();
    }

    /**
     * Rejects brand/chain/store assignments without a concrete scope id. A zero or
     * missing id is the legacy "unset" default; storing it produces scopes the
     * dashboard cannot resolve to a real brand.
     *
     * @param assignment the assignment being saved
     * @return the same assignment when it is valid
     * @throws IllegalArgumentException when a scoped assignment has no positive id
     */
    private AssignmentDto requireScopedId(AssignmentDto assignment) {
        String type = assignment.getScopeType();
        boolean scoped = "BRAND".equals(type) || "CHAIN".equals(type) || "STORE".equals(type);
        if (scoped && (assignment.getScopeId() == null || assignment.getScopeId() <= 0)) {
            throw new IllegalArgumentException("A scope id is required for " + type + " assignments");
        }
        return assignment;
    }

    private void validateAssignments(UserDto userDto) {
        if (userDto.getAssignments() == null) {
            return;
        }
        userDto.getAssignments().forEach(this::requireScopedId);
    }
}
