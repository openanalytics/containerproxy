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
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.saml2.provider.service.metadata.Saml2MetadataResolver;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistration;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistrationRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.SAML_METADATA_MULTI_PATH;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.SAML_METADATA_PATH;

/**
 * Serves SAML Service Provider metadata at /saml/metadata (single-IdP / legacy mode)
 * and /saml/metadata/{registrationId} (multi-IdP mode).
 */
public final class Saml2MetadataFilter extends OncePerRequestFilter {

    public static final String DEFAULT_METADATA_FILE_NAME = "spring_saml_metadata.xml";

    private final Saml2MetadataResolver saml2MetadataResolver;
    private final RelyingPartyRegistrationRepository relyingPartyRegistrationRepository;
    private final String defaultRegistrationId;

    private final RequestMatcher legacyRequestMatcher = PathPatternRequestMatcher.pathPattern(SAML_METADATA_PATH);
    private final RequestMatcher multiRequestMatcher = PathPatternRequestMatcher.pathPattern(SAML_METADATA_MULTI_PATH);

    public Saml2MetadataFilter(RelyingPartyRegistration relyingPartyRegistration,
                               Saml2MetadataResolver saml2MetadataResolver) {
        this.relyingPartyRegistrationRepository = id ->
            relyingPartyRegistration != null && relyingPartyRegistration.getRegistrationId().equals(id)
                ? relyingPartyRegistration
                : null;
        this.defaultRegistrationId = relyingPartyRegistration != null ? relyingPartyRegistration.getRegistrationId() : null;
        this.saml2MetadataResolver = saml2MetadataResolver;
    }

    public Saml2MetadataFilter(RelyingPartyRegistrationRepository relyingPartyRegistrationRepository,
                               String defaultRegistrationId,
                               Saml2MetadataResolver saml2MetadataResolver) {
        this.relyingPartyRegistrationRepository = relyingPartyRegistrationRepository;
        this.defaultRegistrationId = defaultRegistrationId;
        this.saml2MetadataResolver = saml2MetadataResolver;
    }

    @Override
    protected void doFilterInternal(@Nonnull HttpServletRequest request, @Nonnull HttpServletResponse response, @Nonnull FilterChain chain)
        throws ServletException, IOException {

        RequestMatcher.MatchResult multiMatch = this.multiRequestMatcher.matcher(request);
        if (multiMatch.isMatch()) {
            String registrationId = multiMatch.getVariables().get("registrationId");
            RelyingPartyRegistration registration = this.relyingPartyRegistrationRepository.findByRegistrationId(registrationId);
            if (registration == null) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND, "Unknown SAML registrationId: " + registrationId);
                return;
            }
            String metadata = this.saml2MetadataResolver.resolve(registration);
            String fileName = String.format("spring_saml_metadata_%s.xml", registrationId);
            writeMetadataToResponse(response, metadata, fileName);
            return;
        }

        RequestMatcher.MatchResult legacyMatch = this.legacyRequestMatcher.matcher(request);
        if (legacyMatch.isMatch()) {
            RelyingPartyRegistration registration = this.defaultRegistrationId != null
                ? this.relyingPartyRegistrationRepository.findByRegistrationId(this.defaultRegistrationId)
                : null;
            if (registration == null) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND, "Multiple SAML providers configured; use /saml/metadata/{registrationId}");
                return;
            }
            String metadata = this.saml2MetadataResolver.resolve(registration);
            writeMetadataToResponse(response, metadata, DEFAULT_METADATA_FILE_NAME);
            return;
        }

        chain.doFilter(request, response);
    }

    private void writeMetadataToResponse(HttpServletResponse response, String metadata, String fileName)
        throws IOException {
        response.setContentType(MediaType.APPLICATION_XML_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String encodedFileName = URLEncoder.encode(fileName, StandardCharsets.UTF_8);
        String format = "attachment; filename=\"%s\"; filename*=UTF-8''%s";
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, String.format(format, fileName, encodedFileName));
        byte[] bytes = metadata.getBytes(StandardCharsets.UTF_8);
        response.setContentLength(bytes.length);
        response.getOutputStream().write(bytes);
    }

}
