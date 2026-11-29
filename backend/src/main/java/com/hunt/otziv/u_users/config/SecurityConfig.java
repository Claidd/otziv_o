package com.hunt.otziv.u_users.config;

import com.hunt.otziv.common.web.CanonicalRequestPath;
import com.hunt.otziv.config.jwt.service.JwtAuthFilter;
import com.hunt.otziv.manager_daily_summary.service.ManagerReportReviewRestrictionFilter;
import com.hunt.otziv.u_users.service.UserServiceImpl;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@RequiredArgsConstructor
@EnableWebSecurity
@Configuration
@EnableMethodSecurity(securedEnabled = true, jsr250Enabled = true)
public class SecurityConfig {

    private final UserServiceImpl userService;
    private final BCryptPasswordEncoder passwordEncoder;
    private final RequestValidationFilter requestValidationFilter;
    private final JwtAuthFilter jwtAuthFilter;
    private final ManagerReportReviewRestrictionFilter managerReportReviewRestrictionFilter;
    @Autowired(required = false)
    private LocalJwtSecurityStateFilter localJwtSecurityStateFilter;
    @Autowired(required = false)
    private JwtDecoder jwtDecoder;

    @Value("${otziv.legacy.enabled:false}")
    private boolean legacyEnabled;

    @Value("${otziv.security.keycloak.backend-client-id:${keycloak.admin.client-id:otziv-backend}}")
    private String keycloakBackendClientId;

    private static final Set<String> APPLICATION_ROLES = Set.of(
            "ADMIN", "OWNER", "MANAGER", "WORKER", "OPERATOR", "MARKETOLOG", "PERFORMER", "CLIENT"
    );

//    private final JwtRequestFilter jwtRequestFilter;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        if (legacyEnabled) {
            configureLegacySecurity(http);
        } else {
            configureApiSecurity(http);
        }

        http.addFilterBefore(requestValidationFilter, UsernamePasswordAuthenticationFilter.class);
        if (jwtDecoder != null) {
            http.addFilterAfter(
                    new OptionalPublicBearerAuthenticationFilter(jwtDecoder, keycloakJwtAuthenticationConverter()),
                    BearerTokenAuthenticationFilter.class
            );
        }
        if (localJwtSecurityStateFilter != null && jwtDecoder != null) {
            http.addFilterAfter(localJwtSecurityStateFilter, OptionalPublicBearerAuthenticationFilter.class);
            http.addFilterAfter(managerReportReviewRestrictionFilter, LocalJwtSecurityStateFilter.class);
        } else if (localJwtSecurityStateFilter != null) {
            http.addFilterAfter(localJwtSecurityStateFilter, BearerTokenAuthenticationFilter.class);
            http.addFilterAfter(managerReportReviewRestrictionFilter, LocalJwtSecurityStateFilter.class);
        } else if (jwtDecoder != null) {
            http.addFilterAfter(managerReportReviewRestrictionFilter, OptionalPublicBearerAuthenticationFilter.class);
        } else {
            http.addFilterAfter(managerReportReviewRestrictionFilter, BearerTokenAuthenticationFilter.class);
        }

        return http.build();
    }

    private void configureApiSecurity(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    configureApiAuthorization(auth);
                    auth.requestMatchers("/images/**", "/favicon.ico", "/.well-known/acme-challenge/**", "/error").permitAll();
                    auth.anyRequest().denyAll();
                })
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> writeAuthError(response, HttpServletResponse.SC_UNAUTHORIZED, "Сессия закончилась. Войдите в систему заново."))
                        .accessDeniedHandler((request, response, accessDeniedException) -> writeAuthError(response, HttpServletResponse.SC_FORBIDDEN, "У вас нет доступа к этому действию."))
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(publicPaymentAwareBearerTokenResolver())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(keycloakJwtAuthenticationConverter()))
                )
                .cors(AbstractHttpConfigurer::disable);
    }

    private void configureLegacySecurity(HttpSecurity http) throws Exception {
        HttpSessionCsrfTokenRepository csrfTokenRepository = new HttpSessionCsrfTokenRepository();

        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .ignoringRequestMatchers("/api/**", "/webhook", "/webhook/**", "/api/leads/**", "/health")
                )
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers("/css/**", "/font/**", "/images/**", "/js/**", "/webjars/**", "/static/**").permitAll();
                    auth.requestMatchers("/auth", "/login", "/register").permitAll();
                    auth.requestMatchers("/api/index", "/favicon.ico", "/error").permitAll();
                    configureApiAuthorization(auth);
                    configureLegacyAuthorization(auth);
                    auth.anyRequest().authenticated();
                })
                .formLogin(form -> form
                        .loginPage("/login")
                        .loginProcessingUrl("/process-login")
                        .usernameParameter("username")
                        .passwordParameter("password")
                        .defaultSuccessUrl("/", true)
                        .failureUrl("/login?error")
                )
                .logout(logout -> logout
                        .logoutUrl("/custom-logout")
                        .logoutSuccessUrl("/login")
                        .invalidateHttpSession(true)
                        .deleteCookies("JSESSIONID")
                )
//                .sessionManagement(sess -> sess.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            if (request.getRequestURI().startsWith("/api/")) {
                                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                                response.setContentType("application/json;charset=UTF-8");
                                response.getWriter().write("{\"message\":\"Сессия закончилась. Войдите в систему заново.\"}");
                                return;
                            }

                            response.sendRedirect(request.getContextPath() + "/login");
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            if (request.getRequestURI().startsWith("/api/")) {
                                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                                response.setContentType("application/json;charset=UTF-8");
                                response.getWriter().write("{\"message\":\"У вас нет доступа к этому действию.\"}");
                                return;
                            }

                            response.sendRedirect(request.getContextPath() + "/access-denied");
                        })
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .bearerTokenResolver(publicPaymentAwareBearerTokenResolver())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(keycloakJwtAuthenticationConverter()))
                )

                .cors(AbstractHttpConfigurer::disable);
    }

    private void configureApiAuthorization(AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
        auth.requestMatchers("/actuator/health", "/actuator/info", "/actuator/prometheus").permitAll();
        auth.requestMatchers("/api/auth", "/api/auth/**").permitAll();
        auth.requestMatchers(HttpMethod.GET, "/api/mobile-update", "/api/mobile-update/**").permitAll();
        auth.requestMatchers("/api/me").authenticated();
        auth.requestMatchers("/api/me/passkeys", "/api/me/passkeys/**").authenticated();
        auth.requestMatchers(HttpMethod.POST, "/api/me/telegram-link")
                .hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER", "OPERATOR", "MARKETOLOG");
        auth.requestMatchers(HttpMethod.GET, "/api/contractor-payments/me").authenticated();
        auth.requestMatchers("/api/manager-report-review/access-state", "/api/manager-report-review/check-in").authenticated();
        auth.requestMatchers("/api/manager-activity/**").authenticated();
        auth.requestMatchers("/api/mobile/**").authenticated();
        auth.requestMatchers("/api/gamification/**").authenticated();
        auth.requestMatchers("/api/workload-shadow/preferences/me").hasRole("WORKER");
        auth.requestMatchers("/api/personal-reminders", "/api/personal-reminders/**").authenticated();
        auth.requestMatchers("/api/metric-snapshots", "/api/metric-snapshots/**").authenticated();
        auth.requestMatchers("/api/cabinet/profile").authenticated();
        // Diagnostics of inbound WhatsApp messages from groups not linked to any company.
        auth.requestMatchers(HttpMethod.GET, "/api/whatsapp/unlinked-events", "/api/whatsapp/unlinked-events/notices")
                .hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/api/cabinet/whatsapp").hasRole("MANAGER");
        auth.requestMatchers("/api/cabinet/user-info", "/api/cabinet/analyse").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/api/cabinet/team").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers("/api/cabinet/score").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER", "OPERATOR", "MARKETOLOG");
        auth.requestMatchers("/api/cabinet/payment-profile/manual", "/api/cabinet/manual-payment-tasks", "/api/cabinet/manual-payment-tasks/**")
                .hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers(HttpMethod.POST, "/api/ai/reputation/prompts/*/presets/*").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers(HttpMethod.PUT, "/api/ai/reputation/prompts/*").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers(HttpMethod.DELETE, "/api/ai/reputation/prompts/*").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/api/ai/reputation/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "MARKETOLOG");
        // Managers read, add and rename categories; only the owner and administrators delete them.
        auth.requestMatchers(HttpMethod.DELETE, "/api/admin/categories/**", "/api/admin/subcategories/**").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/api/admin/categories", "/api/admin/categories/**", "/api/admin/subcategories", "/api/admin/subcategories/**").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers(HttpMethod.GET, "/api/admin/bots/*").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers("/api/admin/manager-control/**").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        // Global performer automation switches stay with administrators; managers keep day-to-day control.
        auth.requestMatchers(HttpMethod.PUT, "/api/admin/performers/rollout").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers(HttpMethod.POST, "/api/admin/performers/scheduler/run").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/api/admin/performers/**").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers("/api/admin/**").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/api/operator/**").hasAnyRole("ADMIN", "OWNER", "OPERATOR");
        auth.requestMatchers("/api/companies/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "OPERATOR");
        auth.requestMatchers(HttpMethod.GET, "/api/leads/board").hasAnyRole("ADMIN", "OWNER", "MANAGER", "MARKETOLOG");
        auth.requestMatchers(HttpMethod.GET, "/api/leads/edit-options").hasAnyRole("ADMIN", "OWNER", "MANAGER", "MARKETOLOG");
        auth.requestMatchers(HttpMethod.POST, "/api/leads/file-import").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers(HttpMethod.POST, "/api/leads").hasAnyRole("ADMIN", "OWNER", "MANAGER", "OPERATOR", "MARKETOLOG");
        auth.requestMatchers(HttpMethod.PUT, "/api/leads/*").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers(HttpMethod.DELETE, "/api/leads/*").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers(HttpMethod.POST, "/api/leads/*/status/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "MARKETOLOG");
        auth.requestMatchers("/api/review-check/**").permitAll();
        auth.requestMatchers("/api/review-capability", "/api/review-capability/**").permitAll();
        auth.requestMatchers(HttpMethod.GET, "/api/manager/orders/*/edit", "/api/manager/orders/*/details").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(HttpMethod.GET, "/api/manager/orders/*/company-report").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(HttpMethod.POST, "/api/manager/orders/*/company-report").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(HttpMethod.POST, "/api/manager/orders/*/company-report/refresh").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers(
                HttpMethod.PUT,
                "/api/manager/orders/*",
                "/api/manager/orders/*/note",
                "/api/manager/orders/*/company-note",
                "/api/manager/orders/*/reviews/*",
                "/api/manager/orders/*/reviews/*/text",
                "/api/manager/orders/*/reviews/*/answer",
                "/api/manager/orders/*/reviews/*/note"
        ).hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(HttpMethod.PUT, "/api/manager/orders/*/recovery-tasks/*").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(HttpMethod.PUT, "/api/manager/orders/*/bad-review-tasks/*").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(
                HttpMethod.POST,
                "/api/manager/orders/*/status",
                "/api/manager/orders/*/reviews",
                "/api/manager/orders/*/reviews/help-drafts",
                "/api/manager/orders/*/bad-review-tasks/*/complete",
                "/api/manager/orders/*/bad-review-tasks/*/change-bot",
                "/api/manager/orders/*/reviews/*/recovery-tasks",
                "/api/manager/orders/*/reviews/*/help-draft",
                "/api/manager/orders/*/reviews/*/help-drafts",
                "/api/manager/orders/*/recovery-tasks/*/complete"
        ).hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(HttpMethod.POST, "/api/manager/orders/*/recovery-batches/*/client-notified").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers(HttpMethod.POST, "/api/manager/orders/*/reviews/*/photo").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(
                HttpMethod.POST,
                "/api/manager/orders/*/reviews/*/change-bot",
                "/api/manager/orders/*/reviews/*/new-account",
                "/api/manager/orders/*/reviews/*/bots/*/deactivate"
        ).hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(HttpMethod.DELETE, "/api/manager/orders/*").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers(HttpMethod.DELETE, "/api/manager/orders/*/reviews/*").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(HttpMethod.DELETE, "/api/manager/orders/*/recovery-tasks/*").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers(HttpMethod.GET, "/api/orders/*/manual-payment-review")
                .hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers(HttpMethod.POST, "/api/orders/*/manual-payment-review/dispute")
                .hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers("/api/manager/**").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers("/api/worker/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers("/api/performer/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "PERFORMER");
        auth.requestMatchers("/api/bots/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers("/api/payments/public/**").permitAll();
        auth.requestMatchers(HttpMethod.GET, "/api/public/client-offer-files/*").permitAll();
        auth.requestMatchers(HttpMethod.POST, "/api/payments/tbank/webhook").permitAll();
        auth.requestMatchers(HttpMethod.POST, "/api/payments/tochka/webhook").permitAll();
        auth.requestMatchers("/api/common-billing/**").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers("/api/paper-invoices/**").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers("/webhook", "/webhook/**").permitAll();
        // The bridge has its own constant-time token filter and is absent when disabled.
        auth.requestMatchers("/internal/outreach/**").permitAll();
        // Integration routes: JwtAuthFilter grants this authority only after verifying the
        // signed integration token, body checksum and replay guard. Never permitAll here.
        auth.requestMatchers(HttpMethod.POST, "/api/leads/import").hasAuthority(JwtAuthFilter.INTEGRATION_AUTHORITY);
        auth.requestMatchers(HttpMethod.POST, "/api/leads/sync").hasAuthority(JwtAuthFilter.INTEGRATION_AUTHORITY);
        auth.requestMatchers(HttpMethod.POST, "/api/leads/update").hasAuthority(JwtAuthFilter.INTEGRATION_AUTHORITY);
        auth.requestMatchers("/api/leads/modified").hasAuthority(JwtAuthFilter.INTEGRATION_AUTHORITY);
        auth.requestMatchers("/api/dispatch-settings/cron").hasAuthority(JwtAuthFilter.INTEGRATION_AUTHORITY);
    }

    private void configureLegacyAuthorization(AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry auth) {
        auth.requestMatchers("/admin/cities/**").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/.well-known/acme-challenge/**").permitAll();
        auth.requestMatchers("/access-denied").permitAll();
        auth.requestMatchers("/lead/new_lead").hasAnyRole("ADMIN", "OWNER", "OPERATOR", "MARKETOLOG");
        auth.requestMatchers("/").permitAll();
        auth.requestMatchers("/send-message", "/sendEmail").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/admin/dispatch/**").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/admin/**").authenticated();
        auth.requestMatchers("/allUsers/**").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/logs", "/logs/**", "/ws/logs").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/lead/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "MARKETOLOG");
        auth.requestMatchers(HttpMethod.GET, "/bots/*/browser")
                .hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers(HttpMethod.GET, "/bots/bot_add", "/bots/edit/*")
                .hasAnyRole("ADMIN", "OWNER", "WORKER");
        auth.requestMatchers(HttpMethod.POST, "/bots/bot_add", "/bots/edit/*", "/bots/delete/*")
                .hasAnyRole("ADMIN", "OWNER", "WORKER");
        auth.requestMatchers("/bots", "/bots/**").hasAnyRole("ADMIN", "OWNER");
        // Deleting from the old pages stays with the owner and administrators, as on the dictionary page.
        auth.requestMatchers("/categories/delete/**", "/subcategories/delete/**").hasAnyRole("ADMIN", "OWNER");
        auth.requestMatchers("/categories/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "OPERATOR");
        auth.requestMatchers("/subcategories/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "OPERATOR");
        auth.requestMatchers("/operator/**", "/operators", "/operators/**").hasAnyRole("ADMIN", "OWNER", "OPERATOR", "MARKETOLOG");
        auth.requestMatchers("/whatsapp", "/whatsapp/**").hasAnyRole("ADMIN", "OWNER", "OPERATOR", "MARKETOLOG");
        auth.requestMatchers("/telephone/**").hasAnyRole("ADMIN", "OWNER", "OPERATOR", "MARKETOLOG");
        auth.requestMatchers("/companies/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "OPERATOR");
        auth.requestMatchers("/products", "/products/**").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers("/ordersCompany/**", "/ordersDetails/**", "/filial/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers("/review", "/review/editReview/**", "/review/addReviews/**", "/review/deleteReviews/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER");
        auth.requestMatchers("/reviews/**").hasAnyRole("ADMIN", "OWNER", "MANAGER", "WORKER", "OPERATOR");
        auth.requestMatchers("/review/editReviews/**", "/review/editReviewses/**", "/review/c").permitAll();
        auth.requestMatchers("/zp/**", "/payment_check/**", "/orders/**").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers("/worker/**").hasAnyRole("ADMIN", "OWNER", "WORKER", "MANAGER");
        auth.requestMatchers("/cities/**").hasAnyRole("ADMIN", "OWNER", "MANAGER");
        auth.requestMatchers("/phone", "/phone/**").hasAnyRole("ADMIN", "OWNER");
    }

    private void writeAuthError(HttpServletResponse response, int status, String message) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }

    private BearerTokenResolver publicPaymentAwareBearerTokenResolver() {
        DefaultBearerTokenResolver delegate = new DefaultBearerTokenResolver();
        return request -> isBearerOptionalPublicPath(applicationPath(request)) ? null : delegate.resolve(request);
    }

    private static String applicationPath(HttpServletRequest request) {
        return CanonicalRequestPath.of(request);
    }

    private boolean isBearerOptionalPublicPath(String path) {
        if (path == null) {
            return false;
        }
        int matrixSeparator = path.indexOf(';');
        String normalized = matrixSeparator >= 0 ? path.substring(0, matrixSeparator) : path;
        return matchesPathOrDescendant(normalized, "/api/payments/public")
                || matchesPathOrDescendant(normalized, "/api/review-check")
                || matchesPathOrDescendant(normalized, "/api/review-capability")
                || normalized.equals("/api/leads/import")
                || normalized.equals("/api/leads/modified")
                || normalized.equals("/api/leads/sync")
                || normalized.equals("/api/leads/update")
                || normalized.equals("/api/dispatch-settings/cron");
    }

    private boolean matchesPathOrDescendant(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }



//    3
    @Bean
    public DaoAuthenticationProvider daoAuthenticationProvider(){
        DaoAuthenticationProvider daoAuthenticationProvider = new DaoAuthenticationProvider(userService);
        daoAuthenticationProvider.setPasswordEncoder(passwordEncoder);
        return daoAuthenticationProvider;
    }


    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authenticationConfiguration) throws Exception {
        return authenticationConfiguration.getAuthenticationManager();
    }

    private Converter<Jwt, AbstractAuthenticationToken> keycloakJwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter scopeConverter = new JwtGrantedAuthoritiesConverter();

        return jwt -> {
            Set<GrantedAuthority> authorities = new LinkedHashSet<>();

            extractKeycloakRoles(jwt).stream()
                    .map(this::toRoleAuthority)
                    .forEach(authorities::add);

            Collection<GrantedAuthority> scopeAuthorities = scopeConverter.convert(jwt);
            if (scopeAuthorities != null) {
                authorities.addAll(scopeAuthorities);
            }

            String principalName = Optional
                    .ofNullable(jwt.getClaimAsString("preferred_username"))
                    .orElse(jwt.getSubject());

            return new JwtAuthenticationToken(jwt, authorities, principalName);
        };
    }

    private Set<String> extractKeycloakRoles(Jwt jwt) {
        Set<String> roles = new LinkedHashSet<>();

        Collection<String> flatRoles = jwt.getClaimAsStringList("roles");
        if (flatRoles != null) {
            flatRoles.stream().filter(this::isApplicationRole).forEach(roles::add);
        }

        Map<String, Object> realmAccess = jwt.getClaim("realm_access");
        if (realmAccess != null) {
            addApplicationRolesFromObject(roles, realmAccess.get("roles"));
        }

        Map<String, Object> resourceAccess = jwt.getClaim("resource_access");
        if (resourceAccess != null) {
            Object backendAccess = resourceAccess.get(keycloakBackendClientId);
            if (backendAccess instanceof Map<?, ?> clientAccess) {
                addApplicationRolesFromObject(roles, clientAccess.get("roles"));
            }
        }

        return roles;
    }

    private void addApplicationRolesFromObject(Set<String> roles, Object rolesObject) {
        if (rolesObject instanceof Collection<?> values) {
            values.stream()
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .filter(this::isApplicationRole)
                    .forEach(roles::add);
        }
    }

    private boolean isApplicationRole(String role) {
        if (role == null || role.isBlank()) {
            return false;
        }
        String normalized = role.toUpperCase(Locale.ROOT).replaceFirst("^ROLE_", "");
        return APPLICATION_ROLES.contains(normalized);
    }

    private GrantedAuthority toRoleAuthority(String role) {
        String authority = role.startsWith("ROLE_") ? role : "ROLE_" + role;
        return new SimpleGrantedAuthority(authority.toUpperCase(Locale.ROOT));
    }

}
