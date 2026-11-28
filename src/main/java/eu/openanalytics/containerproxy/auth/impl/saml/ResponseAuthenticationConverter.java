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
package eu.openanalytics.containerproxy.auth.impl.saml;

import jakarta.annotation.Nonnull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.saml2.provider.service.authentication.DefaultSaml2AuthenticatedPrincipal;
import org.springframework.security.saml2.provider.service.authentication.OpenSaml5AuthenticationProvider;
import org.springframework.security.saml2.provider.service.authentication.Saml2Authentication;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.NAME_ATTRIBUTE_NAME_ID_VALUE;

public class ResponseAuthenticationConverter implements Converter<OpenSaml5AuthenticationProvider.ResponseToken, AbstractAuthenticationToken> {

    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final SamlProviderConfig.SamlProviderRegistry providerRegistry;

    public ResponseAuthenticationConverter(Environment environment) {
        this(SamlProviderConfig.SamlProviderRegistry.load(environment));
    }

    public ResponseAuthenticationConverter(SamlProviderConfig.SamlProviderRegistry providerRegistry) {
        this.providerRegistry = providerRegistry;
    }

    @Override
    public AbstractAuthenticationToken convert(@Nonnull OpenSaml5AuthenticationProvider.ResponseToken responseToken) {
        Saml2Authentication authentication = OpenSaml5AuthenticationProvider
            .createDefaultResponseAuthenticationConverter()
            .convert(responseToken);

        if (authentication == null || authentication.getPrincipal() == null) {
            throw new IllegalStateException("No authentication found to convert");
        }

        DefaultSaml2AuthenticatedPrincipal principal = (DefaultSaml2AuthenticatedPrincipal) authentication.getPrincipal();
        String registrationId = responseToken.getToken() != null
            && responseToken.getToken().getRelyingPartyRegistration() != null
            ? responseToken.getToken().getRelyingPartyRegistration().getRegistrationId()
            : principal.getRelyingPartyRegistrationId();

        SamlProviderConfig provider = providerRegistry.getProvider(registrationId);
        if (provider == null) {
            provider = providerRegistry.getDefaultProvider();
        }
        if (provider == null) {
            throw new IllegalStateException(String.format("[SAML] No provider configuration found for registrationId '%s'", registrationId));
        }

        String nameId = principal.getName();

        if (provider.isLogAttributes()) {
            logAttributes(principal, registrationId);
        }

        String nameAttribute = provider.getNameAttribute();
        Optional<String> nameValue;
        if (nameAttribute.equalsIgnoreCase(NAME_ATTRIBUTE_NAME_ID_VALUE)) {
            nameValue = Optional.ofNullable(nameId);
        } else {
            nameValue = getSingleAttributeValue(principal, nameAttribute);
        }

        if (nameValue.isEmpty()) {
            throw new UsernameNotFoundException(String.format("[SAML] User: \"%s\" => name attribute missing from SAML assertion", nameId));
        }

        String finalUsername = provider.getUsernamePrefix() + nameValue.get();

        Set<SimpleGrantedAuthority> grantedAuthorities = new LinkedHashSet<>();
        String rolesAttribute = provider.getRolesAttribute();
        if (rolesAttribute != null && !rolesAttribute.trim().isEmpty()) {
            Optional<List<String>> rolesValue = getMultipleAttributeValues(principal, rolesAttribute);
            if (rolesValue.isEmpty()) {
                logger.warn("[SAML] User: \"{}\" (idp=\"{}\") => roles attribute missing from SAML assertion", nameId, registrationId);
            } else {
                String rolesPrefix = provider.getRolesPrefix();
                for (String role : rolesValue.get()) {
                    grantedAuthorities.add(toGrantedAuthority(role, rolesPrefix));
                }
            }
        }

        for (String additionalRole : provider.getAdditionalRoles()) {
            grantedAuthorities.add(toGrantedAuthority(additionalRole, ""));
        }

        List<SimpleGrantedAuthority> authorityList = new ArrayList<>(grantedAuthorities);

        if (provider.isLogAttributes()) {
            logger.warn("[SAML] User: \"{}\" (idp=\"{}\") => has roles \"{}\"", nameId, registrationId, authorityList);
        }

        Saml2AuthenticatedPrincipal customPrincipal = new Saml2AuthenticatedPrincipal(
            nameId,
            finalUsername,
            principal.getAttributes(),
            principal.getSessionIndexes(),
            registrationId != null ? registrationId : provider.getId()
        );

        return new Saml2Authentication(
            customPrincipal,
            authentication.getSaml2Response(),
            authorityList);
    }

    private SimpleGrantedAuthority toGrantedAuthority(String role, String rolesPrefix) {
        String normalized = role.startsWith("ROLE_") ? role.substring("ROLE_".length()) : role;
        if (rolesPrefix != null && !rolesPrefix.isEmpty()) {
            normalized = rolesPrefix + normalized;
        }
        return new SimpleGrantedAuthority("ROLE_" + normalized);
    }

    private void logAttributes(DefaultSaml2AuthenticatedPrincipal principal, String registrationId) {
        for (Map.Entry<String, List<Object>> attribute : principal.getAttributes().entrySet()) {
            logger.info(String.format("[SAML] User: \"%s\" (idp=\"%s\") => attribute => name=\"%s\" => value \"%s\"",
                principal.getName(),
                registrationId,
                attribute.getKey(),
                attribute.getValue().stream().map(Object::toString).collect(Collectors.joining(", "))));
        }
    }

    private Optional<String> getSingleAttributeValue(DefaultSaml2AuthenticatedPrincipal principal, String attributeName) {
        Optional<List<Object>> res = getAttributeIgnoringCase(principal, attributeName);
        if (res.isEmpty() || res.get().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(res.get().getFirst().toString());
    }

    private Optional<List<String>> getMultipleAttributeValues(DefaultSaml2AuthenticatedPrincipal principal, String attributeName) {
        return getAttributeIgnoringCase(principal, attributeName)
            .map(objects -> objects
                .stream()
                .map(Object::toString)
                .toList()
            );
    }

    private Optional<List<Object>> getAttributeIgnoringCase(DefaultSaml2AuthenticatedPrincipal principal, String attributeName) {
        return principal.getAttributes()
            .entrySet()
            .stream()
            .filter(c -> c.getKey().equalsIgnoreCase(attributeName))
            .findAny()
            .map(Map.Entry::getValue);
    }

    public static class Saml2AuthenticatedPrincipal extends DefaultSaml2AuthenticatedPrincipal {

        private static final long serialVersionUID = 1L;

        private final String nameId;

        public Saml2AuthenticatedPrincipal(String nameId, String principalName, Map<String, List<Object>> attributes) {
            super(principalName, attributes);
            this.nameId = nameId;
        }

        public Saml2AuthenticatedPrincipal(String nameId,
                                           String principalName,
                                           Map<String, List<Object>> attributes,
                                           List<String> sessionIndexes,
                                           String relyingPartyRegistrationId) {
            super(principalName, attributes, sessionIndexes != null ? sessionIndexes : List.of());
            this.nameId = nameId;
            if (relyingPartyRegistrationId != null) {
                setRelyingPartyRegistrationId(relyingPartyRegistrationId);
            }
        }

        public String getNameId() {
            return nameId;
        }

    }

}
