package org.gregochr.liminal.config;

import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/** Spring Security setup: a stateless JWT-authenticated API with a small set of public endpoints. */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final Environment environment;

    /** Creates the configuration with the JWT filter and the environment used to detect the production profile. */
    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter, Environment environment) {
        this.environment = environment;
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
    }

    /**
     * Builds the security filter chain: stateless sessions, public login and registration endpoints, and a JWT user
     * role everywhere else under {@code /api}.
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        boolean console = !List.of(environment.getActiveProfiles()).contains("prod");
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Nobody signed in, or a token that has expired, is 401: the screens sign out on that and nothing else.
                .exceptionHandling(failure -> failure
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers(
                                "/api/auth/register",
                                "/api/auth/login",
                                "/actuator/health"
                        ).permitAll()
                        // The H2 console is dev-only. Refused under the prod profile, rather than left to
                        // the last rule below, which lets everything through: application-prod.yml turning the
                        // console off must not be the only thing that keeps it shut.
                        .requestMatchers("/h2-console/**")
                        .access((authentication, request) -> new AuthorizationDecision(console))
                        // The event stream is the one endpoint a ticket may reach. Listed
                        // before /api/** so it wins, and it still accepts a normal JWT.
                        .requestMatchers("/api/events").hasAnyRole("USER", "STREAM")
                        // Everything else needs a real JWT. This is what makes a leaked
                        // stream ticket worthless against the rest of the API — enforced
                        // here, by the authorization layer, rather than by a path comparison
                        // inside JwtAuthenticationFilter.
                        .requestMatchers("/api/**").hasRole("USER")
                        .anyRequest().permitAll()
                )
                .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin())) // H2 console
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /** Provides the BCrypt encoder used to hash and check passwords. */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
