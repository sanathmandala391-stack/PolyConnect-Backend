package com.polyconnect.repository;

import com.polyconnect.entity.Role;
import com.polyconnect.entity.User;
import com.polyconnect.entity.UserStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);
    Optional<User> findByEmail(String email);

    @EntityGraph(attributePaths = {"college", "branch"})
    @Query("SELECT u FROM User u WHERE u.username = :identifier OR u.email = :identifier")
    Optional<User> findByUsernameOrEmailWithOrg(@Param("identifier") String identifier);

    @EntityGraph(attributePaths = {"college", "branch"})
    @Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> findByIdWithOrg(@Param("id") Long id);

    boolean existsByUsername(String username);
    boolean existsByUsernameIgnoreCase(String username);
    boolean existsByEmail(String email);
    boolean existsByEmailIgnoreCase(String email);
    List<User> findByRoleAndStatusAndWhatsappOptInTrue(
            Role role,
            UserStatus status
    );
    List<User> findByRoleAndStatusAndTelegramOptInTrueAndTelegramChatIdIsNotNull(
            Role role,
            UserStatus status
    );
    List<User> findByRoleAndStatus(Role role, UserStatus status);
    List<User> findByCollegeIdAndBranchIdAndRole(Long collegeId, Long branchId, Role role);
}
