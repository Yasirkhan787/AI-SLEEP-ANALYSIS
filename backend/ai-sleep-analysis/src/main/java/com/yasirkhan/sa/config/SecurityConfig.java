package com.yasirkhan.sa.config;

import com.yasirkhan.sa.exception.UnauthorizedException;
import com.yasirkhan.sa.security.DeviceApiKeyFilter;
import com.yasirkhan.sa.security.JwtAuthFilter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final DeviceApiKeyFilter deviceApiKeyFilter;
    private final HandlerExceptionResolver exceptionResolver;

    public SecurityConfig(
        JwtAuthFilter jwtAuthFilter,
        DeviceApiKeyFilter deviceApiKeyFilter,
        @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver
    ) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.deviceApiKeyFilter = deviceApiKeyFilter;
        this.exceptionResolver = exceptionResolver;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint((request, response, authException) -> {
                    Object errorAttr = request.getAttribute(JwtAuthFilter.AUTH_ERROR_ATTR);
                    String message = (errorAttr instanceof String text && !text.isBlank())
                        ? text
                        : "Authentication is required to access this resource.";
                    exceptionResolver.resolveException(request, response, null, new UnauthorizedException(message));
                })
                .accessDeniedHandler((request, response, accessDeniedException) ->
                    exceptionResolver.resolveException(request, response, null, accessDeniedException)
                )
            )
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.POST,
                    "/api/v1/auth/register",
                    "/api/v1/auth/login",
                    "/api/v1/auth/refresh"
                ).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/system/health").permitAll()
                .requestMatchers(
                    "/swagger-ui/**",
                    "/swagger-ui.html",
                    "/v3/api-docs/**"
                ).permitAll()
                .requestMatchers("/api/v1/iot/**").hasRole("DEVICE")
                .anyRequest().hasRole("USER")
            )
            .addFilterBefore(deviceApiKeyFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
            .build();
    }
}
