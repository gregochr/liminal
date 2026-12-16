package org.gregochr.liminal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A registered user. */
@Entity
@Table(name = "users")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String username;

    @Column(nullable = false)
    private String displayName;

    @Column(nullable = false)
    /**
     * BCrypt hash. {@code @JsonIgnore} in both directions on purpose.
     *
     * <p>Outbound: {@code Alarm} used to serialise its owner whole, so an alarm response
     * carried this. Lazy loading and {@code open-in-view: false} meant it threw rather than
     * leaked in practice — luck, not design, and one fetch-type change away from being a real
     * disclosure.
     *
     * <p>Inbound: registration takes a raw password and hashes it in {@code UserService}, so
     * nothing should ever be able to set a hash directly from a request body.
     */
    @JsonIgnore
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;
}
