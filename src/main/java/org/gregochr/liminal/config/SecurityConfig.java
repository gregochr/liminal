package org.gregochr.liminal.config;

import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final Environment environment;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter, Environment environment) {
        this.environment = environment;
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
    }

    /**
     * H2 console paths, but only outside production.
     *
     * <p>Returns an empty matcher array under the prod profile, so the permit rule matches
     * nothing there rather than relying on the console happening to be disabled elsewhere.
     */
    private String[] h2ConsoleMatchers() {
        boolean prod = List.of(environment.getActiveProfiles()).contains("prod");
        return prod ? new String[0] : new String[]{"/h2-console/**"};
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers(
                                "/api/auth/register",
                                "/api/auth/login",
                                "/api/auth/spotify/login",
                                "/api/auth/spotify/callback",
                                "/api/auth/sonos/login",
                                "/api/auth/sonos/callback",
                                "/api/sonos/events",
                                "/actuator/health"
                        ).permitAll()
                        // The H2 console is dev-only. It was permitAll unconditionally, with
                        // CSRF disabled and frameOptions sameOrigin — mitigated in production
                        // only because application-prod.yml happens to disable the console, so
                        // the filter-chain hole outlived the thing it was for.
                        .requestMatchers(h2ConsoleMatchers()).permitAll()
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

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
