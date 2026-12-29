package com.dati.mcp.server.oauth;

import com.dati.auth.domain.service.AuthenticationService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.ClientAddressResolver;
import com.dati.base.RequestContext;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.McpPersonalAuthorization;
import com.dati.mcp.domain.service.McpPersonalOrigin;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.repository.dao.McpPersonalAuthorizationDAO;
import com.dati.mcp.repository.po.McpServicePO;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationContext;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationValidator;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2TokenRevocationAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.dati.mcp.server.oauth.McpPersonalOAuthController.LOGIN;
import static com.dati.mcp.server.oauth.McpPersonalOAuthController.RESOURCE_METADATA;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class McpPersonalOAuthConfig {
    private static final String AUTHORIZE = "/oauth2/authorize";
    private static final String TOKEN = "/oauth2/token";
    private static final String REVOKE = "/oauth2/revoke";
    private static final String SERVER_METADATA = "/.well-known/oauth-authorization-server";
    private static final String RESOURCE = "resource";
    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    private static final RequestMatcher AUTHORIZE_REQUEST = PATHS.matcher(HttpMethod.GET, AUTHORIZE);
    private static final RequestMatcher REVOKE_REQUEST = PATHS.matcher(HttpMethod.POST, REVOKE);
    private static final RequestMatcher OAUTH_REQUESTS = new OrRequestMatcher(
        AUTHORIZE_REQUEST, PATHS.matcher(HttpMethod.POST, TOKEN), REVOKE_REQUEST,
        PATHS.matcher(HttpMethod.GET, SERVER_METADATA));

    @Bean
    AuthorizationServerSettings authorizationServerSettings(McpPersonalOrigin origin) {
        var settings = AuthorizationServerSettings.builder();
        origin.publicOrigin().ifPresent(settings::issuer);
        return settings.build();
    }

    @Bean
    HttpSessionRequestCache personalOAuthRequestCache() {
        var cache = new HttpSessionRequestCache();
        cache.setRequestMatcher(AUTHORIZE_REQUEST);
        cache.setMatchingRequestParameterName(null);
        return cache;
    }

    @Bean
    ServletContextInitializer personalOAuthSessionCookie(McpPersonalOrigin origin) {
        return context -> origin.publicOrigin().ifPresent(ignored -> {
            context.getSessionCookieConfig().setSecure(true);
            context.getSessionCookieConfig().setHttpOnly(true);
        });
    }

    @Bean
    @Order(10)
    SecurityFilterChain personalAuthorizationServer(HttpSecurity http, McpPersonalOrigin origin,
            HttpSessionRequestCache requestCache, McpPersonalClients clients, UserRepository users,
            McpPersonalAuthorizationDAO authorizations, PlatformTransactionManager transactionManager,
            McpActiveSnapshotCache snapshots, PublishedToolDispatcher dispatcher) throws Exception {
        var access = new PersonalAccess(users, snapshots, dispatcher);
        var transactions = new TransactionTemplate(transactionManager);
        var securityContexts = new RequestAttributeSecurityContextRepository();
        http.oauth2AuthorizationServer(server -> {
            http.securityMatcher(server.getEndpointsMatcher());
            server.authorizationServerSettings(authorizationServerSettings(origin))
                .registeredClientRepository(clients)
                .authorizationService(authorizations)
                .authorizationEndpoint(endpoint -> endpoint.authorizationCodeRequestAuthenticationValidator(
                    authorizeValidator(origin, clients, access)))
                .tokenEndpoint(endpoint -> endpoint.authenticationProviders(providers -> providers.replaceAll(provider ->
                    provider instanceof OAuth2AuthorizationCodeAuthenticationProvider
                        ? transactional(provider, transactions, request -> validateCodeExchange(
                            (OAuth2AuthorizationCodeAuthenticationToken) request, authorizations, clients, access, origin))
                        : provider)))
                .clientAuthentication(client -> client
                    .authenticationConverters(converters -> converters.addFirst(McpPersonalOAuthConfig::revocationClient))
                    .authenticationProviders(providers -> providers.addFirst(new PublicRevocationClients(clients))))
                .tokenRevocationEndpoint(endpoint -> endpoint.authenticationProviders(providers -> providers.replaceAll(provider ->
                    provider instanceof OAuth2TokenRevocationAuthenticationProvider
                        ? transactional(provider, transactions, request -> authorizations.lockAccessToken(
                            ((OAuth2TokenRevocationAuthenticationToken) request).getToken()))
                        : provider)))
                .authorizationServerMetadataEndpoint(endpoint -> endpoint.authorizationServerMetadataCustomizer(metadata ->
                    metadata.claims(claims -> {
                        claims.put("grant_types_supported", List.of(AuthorizationGrantType.AUTHORIZATION_CODE.getValue()));
                        claims.put("scopes_supported", List.of(McpPersonalClients.SCOPE));
                        claims.put("authorization_response_iss_parameter_supported", true);
                        claims.put("token_endpoint_auth_methods_supported", List.of("none"));
                        claims.put("revocation_endpoint_auth_methods_supported", List.of("none"));
                        claims.remove("jwks_uri");
                        claims.remove("introspection_endpoint");
                        claims.remove("introspection_endpoint_auth_methods_supported");
                        claims.remove("tls_client_certificate_bound_access_tokens");
                        claims.remove("dpop_signing_alg_values_supported");
                        claims.remove("pushed_authorization_request_endpoint");
                    })));
        });
        http
            .addFilterBefore(transport(origin, OAUTH_REQUESTS, securityContexts), SecurityContextHolderFilter.class)
            .securityContext(context -> context.securityContextRepository(securityContexts))
            .requestCache(cache -> cache.requestCache(requestCache))
            .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
            .exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                new LoginUrlAuthenticationEntryPoint(LOGIN), AUTHORIZE_REQUEST));
        return http.build();
    }

    @Bean
    AuthenticationManager personalOAuthLoginManager(AuthenticationService authentication, UserRepository users,
                                                    ClientAddressResolver addresses) {
        return new McpPersonalLocalLogin(authentication, users, addresses);
    }

    @Bean
    @Order(11)
    SecurityFilterChain personalOAuthWeb(HttpSecurity http, McpPersonalOrigin origin, HttpSessionRequestCache requestCache,
            AuthenticationManager personalOAuthLoginManager) throws Exception {
        http
            .securityMatcher(new OrRequestMatcher(PATHS.matcher(LOGIN), PATHS.matcher(RESOURCE_METADATA),
                PATHS.matcher("/personal/{code}/mcp")))
            .addFilterBefore(transport(origin, request -> true, null), SecurityContextHolderFilter.class)
            .securityContext(context -> context.securityContextRepository(new RequestAttributeSecurityContextRepository()))
            .requestCache(cache -> cache.requestCache(requestCache))
            .authenticationManager(personalOAuthLoginManager)
            .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
            .csrf(csrf -> csrf.requireCsrfProtectionMatcher(PATHS.matcher(HttpMethod.POST, LOGIN)))
            .formLogin(login -> login.loginPage(LOGIN).loginProcessingUrl(LOGIN)
                .authenticationDetailsSource(request -> request)
                .failureUrl(LOGIN + "?error")
                .successHandler((request, response, authenticated) -> {
                    String query = McpPersonalOAuthLoginFlow.resumeAfterLogin(request, authenticated);
                    if (query == null) {
                        response.sendError(HttpServletResponse.SC_BAD_REQUEST);
                        return;
                    }
                    requestCache.removeRequest(request, response);
                    response.sendRedirect(origin.publicOrigin().orElseThrow() + AUTHORIZE + "?" + query);
                }))
            .logout(logout -> logout.disable());
        return http.build();
    }

    private static OncePerRequestFilter transport(McpPersonalOrigin origin, RequestMatcher supported,
            RequestAttributeSecurityContextRepository securityContexts) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                if (!origin.accepts(request)) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    return;
                }
                if (!supported.matches(request)) {
                    response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                    return;
                }
                if (securityContexts != null && AUTHORIZE_REQUEST.matches(request)) {
                    McpPersonalOAuthLoginFlow.authorizeOnce(request, response, securityContexts);
                    response = issuerResponse(response, origin.publicOrigin().orElseThrow());
                }
                chain.doFilter(request, response);
            }
        };
    }

    private static Consumer<OAuth2AuthorizationCodeRequestAuthenticationContext> authorizeValidator(
            McpPersonalOrigin origin, McpPersonalClients clients, PersonalAccess access) {
        return context -> {
            OAuth2AuthorizationCodeRequestAuthenticationToken request = context.getAuthentication();
            var client = context.getRegisteredClient();
            if (!client.getRedirectUris().contains(request.getRedirectUri())) {
                throw new OAuth2AuthorizationCodeRequestAuthenticationException(
                    new OAuth2Error(OAuth2ErrorCodes.INVALID_REQUEST, "Unregistered redirect_uri", null), null);
            }
            OAuth2AuthorizationCodeRequestAuthenticationValidator.DEFAULT_SCOPE_VALIDATOR.accept(context);
            if (!"S256".equals(request.getAdditionalParameters().get(PkceParameterNames.CODE_CHALLENGE_METHOD))) {
                throw new OAuth2AuthorizationCodeRequestAuthenticationException(
                    new OAuth2Error(OAuth2ErrorCodes.INVALID_REQUEST, "S256 PKCE is required", null), request);
            }
            var service = clients.published(client).orElseThrow(() -> new OAuth2AuthorizationCodeRequestAuthenticationException(
                new OAuth2Error(OAuth2ErrorCodes.INVALID_CLIENT), null));
            if (!matchesResource(request.getAdditionalParameters().get(RESOURCE), origin.resource(service.getCode()))) {
                throw new OAuth2AuthorizationCodeRequestAuthenticationException(new OAuth2Error("invalid_target"), request);
            }
            Authentication principal = (Authentication) request.getPrincipal();
            if (principal != null && principal.isAuthenticated() && !(principal instanceof AnonymousAuthenticationToken)
                    && !access.allowed(principal, service)) {
                throw new OAuth2AuthorizationCodeRequestAuthenticationException(
                    new OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED), request);
            }
        };
    }

    private static void validateCodeExchange(OAuth2AuthorizationCodeAuthenticationToken request,
            McpPersonalAuthorizationDAO authorizations, McpPersonalClients clients, PersonalAccess access,
            McpPersonalOrigin origin) {
        if (!authorizations.lockCode(request.getCode())) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
        }
        var grant = authorizations.findByToken(request.getCode(), McpPersonalAuthorizationDAO.CODE);
        if (grant == null) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
        }
        var service = clients.published(clients.findById(grant.getRegisteredClientId()))
            .orElseThrow(() -> new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT));
        if (!access.allowed(McpPersonalAuthorization.principal(grant), service)) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
        }
        OAuth2AuthorizationRequest original = grant.getAttribute(OAuth2AuthorizationRequest.class.getName());
        String resource = origin.resource(service.getCode());
        if (!matchesResource(request.getAdditionalParameters().get(RESOURCE), resource)
                || !matchesResource(original.getAdditionalParameters().get(RESOURCE), resource)) {
            throw new OAuth2AuthenticationException("invalid_target");
        }
    }

    private static boolean matchesResource(Object requested, String resource) {
        return requested == null || resource.equals(requested);
    }

    private static AuthenticationProvider transactional(AuthenticationProvider provider, TransactionTemplate transactions,
                                                         Consumer<Authentication> beforeAuthentication) {
        return new AuthenticationProvider() {
            @Override
            public Authentication authenticate(Authentication request) {
                Object outcome = transactions.execute(status -> {
                    try {
                        beforeAuthentication.accept(request);
                        return provider.authenticate(request);
                    } catch (OAuth2AuthenticationException failure) {
                        return failure;
                    }
                });
                if (outcome instanceof OAuth2AuthenticationException failure) {
                    throw failure;
                }
                return (Authentication) outcome;
            }

            @Override
            public boolean supports(Class<?> authentication) {
                return provider.supports(authentication);
            }
        };
    }

    private static Authentication revocationClient(HttpServletRequest request) {
        if (!REVOKE_REQUEST.matches(request)) {
            return null;
        }
        String[] values = request.getParameterValues("client_id");
        if (values == null || values.length != 1 || values[0].isBlank()) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT);
        }
        return new PublicRevocationClientToken(values[0]);
    }

    private static final class PublicRevocationClientToken extends OAuth2ClientAuthenticationToken {
        private PublicRevocationClientToken(String clientId) {
            super(clientId, ClientAuthenticationMethod.NONE, null, Map.of());
        }
    }

    private record PublicRevocationClients(McpPersonalClients clients) implements AuthenticationProvider {
        @Override
        public Authentication authenticate(Authentication request) {
            var client = clients.findByClientId(request.getName());
            if (client == null) {
                throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT);
            }
            return new OAuth2ClientAuthenticationToken(client, ClientAuthenticationMethod.NONE, null);
        }

        @Override
        public boolean supports(Class<?> authentication) {
            return PublicRevocationClientToken.class.equals(authentication);
        }
    }

    private record PersonalAccess(UserRepository users, McpActiveSnapshotCache snapshots, PublishedToolDispatcher dispatcher) {
        boolean allowed(Authentication principal, McpServicePO service) {
            var account = McpPersonalAuthorization.currentAccount(users, principal);
            if (account.isEmpty()) {
                return false;
            }
            var snapshot = snapshots.get(service.getId(), service.getActiveVersionId());
            if (snapshot == null) {
                return false;
            }
            RequestContext.markPersonalMcpCall(UserMapper.toUser(account.orElseThrow()));
            try {
                return !dispatcher.visibleScopes(service.getId(), snapshot).subjects().isEmpty();
            } finally {
                RequestContext.clear();
            }
        }
    }

    private static HttpServletResponse issuerResponse(HttpServletResponse response, String issuer) {
        return new HttpServletResponseWrapper(response) {
            @Override
            public void sendRedirect(String location) throws IOException {
                super.sendRedirect(withIssuer(location));
            }

            @Override
            public void setHeader(String name, String value) {
                super.setHeader(name, "Location".equalsIgnoreCase(name) ? withIssuer(value) : value);
            }

            private String withIssuer(String location) {
                for (var desktop : McpPersonalClients.Desktop.values()) {
                    if (location.startsWith(desktop.callback() + "?")) {
                        return location + "&iss=" + UriUtils.encodeQueryParam(issuer, StandardCharsets.UTF_8);
                    }
                }
                return location;
            }
        };
    }
}
