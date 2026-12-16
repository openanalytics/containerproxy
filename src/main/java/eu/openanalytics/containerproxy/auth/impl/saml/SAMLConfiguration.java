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

import jakarta.inject.Inject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.security.saml2.core.Saml2X509Credential;
import org.springframework.security.saml2.provider.service.authentication.OpenSaml5AuthenticationProvider;
import org.springframework.security.saml2.provider.service.registration.InMemoryRelyingPartyRegistrationRepository;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistration;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistrationRepository;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistrations;
import org.springframework.security.saml2.provider.service.registration.Saml2MessageBinding;
import org.springframework.security.saml2.provider.service.web.DefaultRelyingPartyRegistrationResolver;
import org.springframework.security.saml2.provider.service.web.RelyingPartyRegistrationResolver;
import org.springframework.security.saml2.provider.service.web.Saml2AuthenticationTokenConverter;
import org.springframework.security.saml2.provider.service.web.authentication.OpenSaml5AuthenticationRequestResolver;
import org.springframework.security.saml2.provider.service.web.authentication.Saml2AuthenticationRequestResolver;
import org.springframework.security.saml2.provider.service.web.authentication.logout.OpenSaml5LogoutRequestResolver;
import org.springframework.security.saml2.provider.service.web.authentication.logout.Saml2LogoutRequestResolver;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

@Configuration
@ConditionalOnProperty(name = "proxy.authentication", havingValue = "saml")
public class SAMLConfiguration {

    public static final String DEFAULT_NAME_ATTRIBUTE = "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/emailaddress";
    public static final String NAME_ATTRIBUTE_NAME_ID_VALUE = "https://shinyproxy.io/nameid";

    public static final String PROP_LOG_ATTRIBUTES = "proxy.saml.log-attributes";
    public static final String PROP_FORCE_AUTHN = "proxy.saml.force-authn";
    public static final String PROP_NAME_ATTRIBUTE = "proxy.saml.name-attribute";
    public static final String PROP_ROLES_ATTRIBUTE = "proxy.saml.roles-attribute";
    public static final String PROP_KEYSTORE = "proxy.saml.keystore";
    public static final String PROP_ENCRYPTION_CERT_NAME = "proxy.saml.encryption-cert-name";
    public static final String PROP_ENCRYPTION_CERT_PASSWORD = "proxy.saml.encryption-cert-password";
    public static final String PROP_ENCRYPTION_KEYSTORE_PASSWORD = "proxy.saml.keystore-password";
    public static final String PROP_APP_ENTITY_ID = "proxy.saml.app-entity-id";
    public static final String PROP_BASE_URL = "proxy.saml.app-base-url";
    public static final String PROP_METADATA_URL = "proxy.saml.idp-metadata-url";
    public static final String PROP_SUCCESS_LOGOUT_URL = "proxy.saml.logout-url";
    public static final String PROP_SAML_LOGOUT_METHOD = "proxy.saml.logout-method";
    public static final String PROP_PROVIDERS = "proxy.saml.providers";
    public static final String PROP_USERNAME_PREFIX = "proxy.saml.username-prefix";
    public static final String PROP_ROLES_PREFIX = "proxy.saml.roles-prefix";

    public static final String REG_ID = "shinyproxy";

    public static final String SAML_SERVICE_LOCATION_PATH = "/saml/SSO";
    public static final String SAML_SERVICE_LOCATION_MULTI_PATH = "/saml/SSO/{registrationId}";
    public static final String SAML_LOGOUT_SERVICE_LOCATION_PATH = "/saml/logout";
    public static final String SAML_LOGOUT_SERVICE_RESPONSE_LOCATION_PATH = "/saml/SingleLogout";
    public static final String SAML_LOGOUT_SERVICE_RESPONSE_MULTI_PATH = "/saml/SingleLogout/{registrationId}";
    public static final String SAML_METADATA_PATH = "/saml/metadata";
    public static final String SAML_METADATA_MULTI_PATH = "/saml/metadata/{registrationId}";

    private final Logger logger = LogManager.getLogger(getClass());

    @Inject
    private Environment environment;

    @Inject
    private ResourceLoader resourceLoader;

    @Bean
    public SamlProviderConfig.SamlProviderRegistry samlProviderRegistry() {
        return SamlProviderConfig.SamlProviderRegistry.load(environment);
    }

    @Bean
    public RelyingPartyRegistrationRepository relyingPartyRegistration(SamlProviderConfig.SamlProviderRegistry registry)
        throws IOException, GeneralSecurityException {

        List<RelyingPartyRegistration> registrations = new ArrayList<>();
        boolean multiIdpMode = registry.isMultiIdpMode();

        for (SamlProviderConfig provider : registry.getProviders()) {
            String acsPath = multiIdpMode
                ? SAML_SERVICE_LOCATION_PATH + "/" + provider.getId()
                : SAML_SERVICE_LOCATION_PATH;
            String sloResponsePath = multiIdpMode
                ? SAML_LOGOUT_SERVICE_RESPONSE_LOCATION_PATH + "/" + provider.getId()
                : SAML_LOGOUT_SERVICE_RESPONSE_LOCATION_PATH;

            RelyingPartyRegistration.Builder builder;
            try {
                builder = RelyingPartyRegistrations.fromMetadataLocation(provider.getIdpMetadataUrl());
            } catch (Exception e) {
                throw new IllegalStateException(
                    String.format("[SAML] Failed to load IdP metadata for provider '%s' from '%s': %s",
                        provider.getId(), provider.getIdpMetadataUrl(), e.getMessage()),
                    e
                );
            }

            builder
                .assertionConsumerServiceLocation(buildUrl(provider.getAppBaseUrl(), acsPath))
                .registrationId(provider.getId())
                .entityId(provider.getAppEntityId())
                .singleLogoutServiceBinding(Saml2MessageBinding.POST)
                .singleLogoutServiceLocation(buildUrl(provider.getAppBaseUrl(), SAML_LOGOUT_SERVICE_LOCATION_PATH))
                .singleLogoutServiceResponseLocation(buildUrl(provider.getAppBaseUrl(), sloResponsePath));

            Saml2X509Credential signingCredential = getSigningCredential(provider);
            if (signingCredential != null) {
                builder.signingX509Credentials(c -> c.add(signingCredential));
            }

            registrations.add(builder.build());
            logger.info("[SAML] Registered IdP provider '{}' (entityId='{}', acs='{}')",
                provider.getId(), provider.getAppEntityId(), buildUrl(provider.getAppBaseUrl(), acsPath));
        }

        return new InMemoryRelyingPartyRegistrationRepository(registrations);
    }

    @Bean
    public RelyingPartyRegistrationResolver relyingPartyRegistrationResolver(
        RelyingPartyRegistrationRepository relyingPartyRegistrationRepository,
        SamlProviderConfig.SamlProviderRegistry registry) {
        if (!registry.isMultiIdpMode()) {
            // In legacy single-IdP mode the registrationId is not part of the URL.
            return (request, relyingPartyRegistrationId) -> relyingPartyRegistrationRepository.findByRegistrationId(REG_ID);
        }
        return new DefaultRelyingPartyRegistrationResolver(relyingPartyRegistrationRepository);
    }

    @Bean
    public Saml2AuthenticationRequestResolver saml2AuthenticationRequestResolver(
        RelyingPartyRegistrationResolver relyingPartyRegistrationResolver,
        SamlProviderConfig.SamlProviderRegistry registry) {
        OpenSaml5AuthenticationRequestResolver resolver = new OpenSaml5AuthenticationRequestResolver(relyingPartyRegistrationResolver);
        resolver.setAuthnRequestCustomizer(context -> {
            String regId = context.getRelyingPartyRegistration().getRegistrationId();
            SamlProviderConfig provider = registry.getProvider(regId);
            if (provider != null && provider.isForceAuthn()) {
                context.getAuthnRequest().setForceAuthn(true);
            }
        });
        return resolver;
    }

    @Bean
    public Saml2AuthenticationTokenConverter saml2AuthenticationTokenConverter(
        RelyingPartyRegistrationResolver relyingPartyRegistrationResolver) {
        return new Saml2AuthenticationTokenConverter(relyingPartyRegistrationResolver);
    }

    @Bean
    public Saml2LogoutRequestResolver saml2LogoutRequestResolver(
        RelyingPartyRegistrationResolver relyingPartyRegistrationResolver) {
        return new OpenSaml5LogoutRequestResolver(relyingPartyRegistrationResolver);
    }

    @Bean
    public OpenSaml5AuthenticationProvider openSamlAuthenticationProvider(SamlProviderConfig.SamlProviderRegistry registry) {
        OpenSaml5AuthenticationProvider authenticationProvider = new OpenSaml5AuthenticationProvider();
        authenticationProvider.setResponseAuthenticationConverter(new ResponseAuthenticationConverter(registry));
        return authenticationProvider;
    }

    private String buildUrl(String baseUrl, String path) {
        return ServletUriComponentsBuilder.fromUriString(baseUrl).path(path).toUriString();
    }

    private Saml2X509Credential getSigningCredential(SamlProviderConfig provider) throws GeneralSecurityException, IOException {
        String certName = provider.getEncryptionCertName();
        String certPW = provider.getEncryptionCertPassword();
        String keyStorePath = provider.getKeystore();

        if (certName == null || certPW == null || keyStorePath == null) {
            return null;
        }

        String keystorePW = provider.getKeystorePassword() != null ? provider.getKeystorePassword() : certPW;

        KeyStore ks = KeyStore.getInstance("pkcs12");
        try (InputStream is = openKeystoreStream(keyStorePath)) {
            ks.load(is, keystorePW.toCharArray());
        }

        Key key = ks.getKey(certName, certPW.toCharArray());
        Certificate certificate = ks.getCertificate(certName);
        if (key == null || certificate == null) {
            throw new IllegalArgumentException(
                String.format("[SAML] Key or certificate alias '%s' not found in keystore '%s' for provider '%s'",
                    certName, keyStorePath, provider.getId())
            );
        }

        return Saml2X509Credential.signing((PrivateKey) key, (X509Certificate) certificate);
    }

    private InputStream openKeystoreStream(String keyStorePath) throws IOException {
        if (keyStorePath.startsWith("classpath:") || keyStorePath.startsWith("file:")) {
            Resource resource = resourceLoader.getResource(keyStorePath);
            return resource.getInputStream();
        }
        return Files.newInputStream(Paths.get(keyStorePath));
    }

}
