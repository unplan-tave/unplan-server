package com.unplan.unplanserver.demo;

import com.unplan.unplanserver.global.filter.JwtFilter;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@Profile("demo")
public class DemoSecurity {
    @Bean @Order(0)
    SecurityFilterChain demoChain(HttpSecurity http, JwtFilter jwt) throws Exception {
        return http.securityMatcher("/demo", "/demo/**")
                .csrf(c -> c.disable())
                .cors(c -> {})
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.requestMatchers("/demo", "/demo/", "/demo/info", "/demo/login").permitAll().anyRequest().authenticated())
                .addFilterBefore(jwt, UsernamePasswordAuthenticationFilter.class).build();
    }
}
