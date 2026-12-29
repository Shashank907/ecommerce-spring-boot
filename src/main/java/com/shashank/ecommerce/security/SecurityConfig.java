package com.shashank.ecommerce.security;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@RequiredArgsConstructor
public class SecurityConfig {


    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final CustomAuthenticationEntryPoint authenticationEntryPoint;
    private final CustomAccessDeniedHandler accessDeniedHandler;
    private final OwnershipChecker ownershipChecker;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http) throws Exception {

        http
                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                .csrf(csrf -> csrf.disable())

                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(
                                authenticationEntryPoint
                        )
                        .accessDeniedHandler(
                                accessDeniedHandler
                        )
                )

                .authorizeHttpRequests(auth -> auth

                        .requestMatchers(
                                "/auth/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/v3/api-docs/**"
                        )
                        .permitAll()

                        .requestMatchers("/admin/**")
                        .hasRole("ADMIN")

                        // Anyone can browse the catalogue, even without a token
                        .requestMatchers(
                                HttpMethod.GET,
                                "/products/**",
                                "/categories/**"
                        )
                        .permitAll()

                        // Only admins can change the catalogue and stock
                        .requestMatchers(
                                HttpMethod.POST,
                                "/products/**",
                                "/categories/**"
                        )
                        .hasRole("ADMIN")

                        .requestMatchers(
                                HttpMethod.PUT,
                                "/products/**",
                                "/categories/**",
                                "/inventory/**"
                        )
                        .hasRole("ADMIN")

                        .requestMatchers(
                                HttpMethod.PATCH,
                                "/products/**",
                                "/categories/**"
                        )
                        .hasRole("ADMIN")

                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/products/**",
                                "/categories/**"
                        )
                        .hasRole("ADMIN")

                        // Any logged-in user can see their own profile
                        .requestMatchers(
                                HttpMethod.GET,
                                "/users/me"
                        )
                        .authenticated()

                        // Only admins can manage user accounts
                        .requestMatchers(
                                "/users",
                                "/users/*"
                        )
                        .hasRole("ADMIN")

                        // Only admins can change order status or payment results
                        .requestMatchers(
                                HttpMethod.PUT,
                                "/users/*/orders/*/status"
                        )
                        .hasRole("ADMIN")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/orders/*/payment/success",
                                "/orders/*/payment/failed",
                                "/orders/*/payment/refund"
                        )
                        .hasRole("ADMIN")

                        // Users can only open their own data (admins can open any)
                        .requestMatchers("/users/{userId}/**")
                        .access((authentication, context) ->
                                new AuthorizationDecision(
                                        ownershipChecker.canAccessUser(
                                                authentication.get(),
                                                context.getVariables().get("userId")
                                        )
                                )
                        )

                        .requestMatchers("/orders/{orderId}/**")
                        .access((authentication, context) ->
                                new AuthorizationDecision(
                                        ownershipChecker.canAccessOrder(
                                                authentication.get(),
                                                context.getVariables().get("orderId")
                                        )
                                )
                        )

                        .anyRequest()
                        .authenticated()
                )

                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }
    @Bean
    public AuthenticationManager authenticationManager(
            org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration configuration)
            throws Exception {

        return configuration.getAuthenticationManager();
    }


}
