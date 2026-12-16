/*
 * ContainerProxy
 *
 * Copyright (C) 2016-2026 Open Analytics
 *
 * ===========================================================================
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the Apache License as published by
 * The Apache Software Foundation, either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * Apache License for more details.
 *
 * You should have received a copy of the Apache License
 * along with this program.  If not, see <http://www.apache.org/licenses/>
 */
package eu.openanalytics.containerproxy.auth.impl;

import eu.openanalytics.containerproxy.auth.IAuthenticationBackend;
import eu.openanalytics.containerproxy.auth.impl.saml.AuthenticationFailureHandler;
import eu.openanalytics.containerproxy.auth.impl.saml.DisableSaml2LogoutRequestFilterFilter;
import eu.openanalytics.containerproxy.auth.impl.saml.Saml2MetadataFilter;
import eu.openanalytics.containerproxy.auth.impl.saml.SamlProviderConfig;
import eu.openanalytics.containerproxy.util.ContextPathHelper;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.saml2.provider.service.authentication.OpenSaml5AuthenticationProvider;
import org.springframework.security.saml2.provider.service.authentication.Saml2AuthenticatedPrincipal;
import org.springframework.security.saml2.provider.service.metadata.OpenSaml5MetadataResolver;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistrationRepository;
import org.springframework.security.saml2.provider.service.web.Saml2AuthenticationTokenConverter;
import org.springframework.security.saml2.provider.service.web.authentication.Saml2AuthenticationRequestResolver;
import org.springframework.security.saml2.provider.service.web.authentication.Saml2WebSsoAuthenticationFilter;
import org.springframework.security.saml2.provider.service.web.authentication.logout.Saml2LogoutRequestFilter;
import org.springframework.security.saml2.provider.service.web.authentication.logout.Saml2LogoutRequestResolver;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.RedirectStrategy;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.CorsFilter;

import java.util.List;
import java.util.Optional;

import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_SAML_LOGOUT_METHOD;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_SUCCESS_LOGOUT_URL;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.REG_ID;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.SAML_LOGOUT_SERVICE_LOCATION_PATH;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.SAML_LOGOUT_SERVICE_RESPONSE_LOCATION_PATH;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.SAML_LOGOUT_SERVICE_RESPONSE_MULTI_PATH;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.SAML_SERVICE_LOCATION_MULTI_PATH;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.SAML_SERVICE_LOCATION_PATH;

@Component
@ConditionalOnProperty(name = "proxy.authentication", havingValue = "saml")
public class SAMLAuthenticationBackend implements IAuthenticationBackend {

    public static final String NAME = "saml";

    private static final RequestMatcher MULTI_SLO_RESPONSE_MATCHER =
        PathPatternRequestMatcher.pathPattern(SAML_LOGOUT_SERVICE_RESPONSE_MULTI_PATH);

    @Inject
    private Environment environment;

    @Inject
    private SamlProviderConfig.SamlProviderRegistry providerRegistry;

    @Inject
    private OpenSaml5AuthenticationProvider samlAuthenticationProvider;

    @Autowired
    private RelyingPartyRegistrationRepository relyingPartyRegistrationRepository;

    @Inject
    private Saml2AuthenticationRequestResolver saml2AuthenticationRequestResolver;

    @Inject
    private Saml2AuthenticationTokenConverter saml2AuthenticationTokenConverter;

    @Inject
    private Saml2LogoutRequestResolver saml2LogoutRequestResolver;

    @Inject
    @Lazy
    private SavedRequestAwareAuthenticationSuccessHandler successHandler;

    @Inject
    private ContextPathHelper contextPathHelper;

    public static String determineLogoutSuccessURL(Environment environment) {
        String logoutURL = environment.getProperty(PROP_SUCCESS_LOGOUT_URL);
        if (logoutURL == null || logoutURL
            .trim()
            .isEmpty()) {
            logoutURL = "/";
        }
        return logoutURL;
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public boolean hasAuthorization() {
        return true;
    }

    @Override
    public void configureHttpSecurity(HttpSecurity http) throws Exception {
        SamlProviderConfig defaultProvider = providerRegistry.getDefaultProvider();
        String defaultRegId = defaultProvider != null ? defaultProvider.getId() : null;
        Saml2MetadataFilter metadataFilter = new Saml2MetadataFilter(
            relyingPartyRegistrationRepository,
            defaultRegId,
            new OpenSaml5MetadataResolver()
        );

        AuthenticationFailureHandler failureHandler = new AuthenticationFailureHandler();
        String loginProcessingUrl = providerRegistry.isMultiIdpMode()
            ? SAML_SERVICE_LOCATION_MULTI_PATH
            : SAML_SERVICE_LOCATION_PATH;
        String logoutResponseUrl = providerRegistry.isMultiIdpMode()
            ? SAML_LOGOUT_SERVICE_RESPONSE_MULTI_PATH
            : SAML_LOGOUT_SERVICE_RESPONSE_LOCATION_PATH;

        http
            .saml2Login(saml -> saml
                .loginPage("/login")
                .relyingPartyRegistrationRepository(relyingPartyRegistrationRepository)
                .authenticationRequestResolver(saml2AuthenticationRequestResolver)
                .authenticationConverter(saml2AuthenticationTokenConverter)
                .loginProcessingUrl(loginProcessingUrl)
                .authenticationManager(new ProviderManager(samlAuthenticationProvider))
                .failureHandler(failureHandler)
                .successHandler(successHandler))
            .saml2Logout(saml -> {
                saml.relyingPartyRegistrationRepository(relyingPartyRegistrationRepository)
                    .logoutUrl(SAML_LOGOUT_SERVICE_LOCATION_PATH)
                    .logoutResponse(r -> r.logoutUrl(logoutResponseUrl))
                    .logoutRequest(r -> r.logoutRequestResolver(saml2LogoutRequestResolver));

                saml.addObjectPostProcessor(
                    new ObjectPostProcessor<LogoutFilter>() {
                        @Override
                        public <O extends LogoutFilter> O postProcess(O object) {
                            // override method from POST to GET
                            RequestMatcher logout = PathPatternRequestMatcher.pathPattern(HttpMethod.GET, SAML_LOGOUT_SERVICE_LOCATION_PATH);
                            RequestMatcher samlRequestMatcher = new Saml2RequestMatcher();
                            object.setLogoutRequestMatcher(new AndRequestMatcher(logout, samlRequestMatcher));
                            return object;
                        }
                    }
                );

                saml.addObjectPostProcessor(
                    new ObjectPostProcessor<Saml2LogoutRequestFilter>() {
                        @Override
                        public <O extends Saml2LogoutRequestFilter> O postProcess(O object) {
                            // override the name of the filter, so it can be used in DisableSaml2LogoutRequestFilterFilter
                            // See #33066.
                            object.setBeanName("Saml2LogoutRequestFilter");
                            return object;
                        }
                    });
            })
            .addFilterBefore(metadataFilter, Saml2WebSsoAuthenticationFilter.class)
            .addFilterAfter(new DisableSaml2LogoutRequestFilterFilter(), CorsFilter.class);
    }

    @Override
    public void configureAuthenticationManagerBuilder(AuthenticationManagerBuilder auth) {
    }

    @Override
    public String getLogoutURL() {
        SamlProviderConfig provider = resolveProviderForAuthentication(SecurityContextHolder.getContext().getAuthentication());
        SamlProviderConfig.LogoutMethod logoutMethod;
        if (provider != null) {
            logoutMethod = provider.getLogoutMethod();
        } else {
            logoutMethod = environment.getProperty(PROP_SAML_LOGOUT_METHOD, SamlProviderConfig.LogoutMethod.class, SamlProviderConfig.LogoutMethod.LOCAL);
        }
        if (logoutMethod == SamlProviderConfig.LogoutMethod.LOCAL) {
            return "/logout";
        }
        return SAML_LOGOUT_SERVICE_LOCATION_PATH; // LogoutMethod.SAML
    }

    @Override
    public String getLogoutSuccessURL() {
        SamlProviderConfig provider = resolveProviderForAuthentication(SecurityContextHolder.getContext().getAuthentication());
        if (provider != null) {
            return provider.getLogoutUrl();
        }
        return determineLogoutSuccessURL(environment);
    }

    @Override
    public LogoutSuccessHandler getLogoutSuccessHandler() {
        RedirectStrategy redirectStrategy = new DefaultRedirectStrategy();
        return (request, response, authentication) -> {
            SamlProviderConfig provider = resolveProviderForAuthentication(authentication);
            if (provider == null && request != null) {
                RequestMatcher.MatchResult match = MULTI_SLO_RESPONSE_MATCHER.matcher(request);
                if (match.isMatch()) {
                    provider = providerRegistry.getProvider(match.getVariables().get("registrationId"));
                }
            }
            String targetUrl = provider != null ? provider.getLogoutUrl() : determineLogoutSuccessURL(environment);
            redirectStrategy.sendRedirect(request, response, targetUrl);
        };
    }

    public String getLoginRedirectURI() {
        SamlProviderConfig defaultProvider = providerRegistry.getDefaultProvider();
        String regId = defaultProvider != null ? defaultProvider.getId() : REG_ID;
        return getLoginRedirectURI(regId);
    }

    public String getLoginRedirectURI(String registrationId) {
        return contextPathHelper.withoutEndingSlash()
            + "/saml2/authenticate/"
            + registrationId;
    }

    public boolean hasMultipleProviders() {
        return providerRegistry.hasMultipleProviders();
    }

    public Optional<String> resolveLoginRegistrationId(HttpServletRequest request, Optional<String> idpParam) {
        if (!providerRegistry.hasMultipleProviders()) {
            SamlProviderConfig defaultProvider = providerRegistry.getDefaultProvider();
            return Optional.of(defaultProvider != null ? defaultProvider.getId() : REG_ID);
        }

        if (idpParam != null && idpParam.isPresent()) {
            SamlProviderConfig matched = providerRegistry.getProvider(idpParam.get().trim());
            if (matched != null) {
                return Optional.of(matched.getId());
            }
        }

        if (request != null) {
            SamlProviderConfig byHost = providerRegistry.findByHostname(request.getServerName());
            if (byHost != null) {
                return Optional.of(byHost.getId());
            }
        }

        return Optional.empty();
    }

    public List<SamlProviderView> getProviderViews() {
        return providerRegistry.getProviders().stream()
            .map(p -> new SamlProviderView(p.getId(), p.getDisplayName(), getLoginRedirectURI(p.getId())))
            .toList();
    }

    private SamlProviderConfig resolveProviderForAuthentication(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof Saml2AuthenticatedPrincipal principal) {
            SamlProviderConfig provider = providerRegistry.getProvider(principal.getRelyingPartyRegistrationId());
            if (provider != null) {
                return provider;
            }
        }
        return providerRegistry.getDefaultProvider();
    }

    public record SamlProviderView(String id, String displayName, String loginUrl) {
    }

    private static class Saml2RequestMatcher implements RequestMatcher {

        @Override
        public boolean matches(HttpServletRequest request) {
            Authentication authentication = SecurityContextHolder
                .getContext()
                .getAuthentication();
            if (authentication == null) {
                return false;
            }
            return authentication.getPrincipal() instanceof Saml2AuthenticatedPrincipal;
        }

    }

}
