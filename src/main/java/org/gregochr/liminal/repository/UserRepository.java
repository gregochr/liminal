package org.gregochr.liminal.repository;

import org.gregochr.liminal.model.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Stores users. */
public interface UserRepository extends JpaRepository<User, Long> {

    /** Finds a user by username. */
    Optional<User> findByUsername(String username);

    /** Tells whether a username is already taken. */
    boolean existsByUsername(String username);
}
