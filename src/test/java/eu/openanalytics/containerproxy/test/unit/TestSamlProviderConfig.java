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
package eu.openanalytics.containerproxy.test.unit;

import eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration;
import eu.openanalytics.containerproxy.auth.impl.saml.SamlProviderConfig;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TestSamlProviderConfig {

    @Test
    public void testLegacySingleIdpConfiguration() {
        MockEnvironment env = new MockEnvironment()
            .withProperty("proxy.saml.app-base-url", "https://sp.example.com")
            .withProperty("proxy.saml.idp-metadata-url", "https://idp.example.com/metadata")
            .withProperty("proxy.saml.app-entity-id", "https://sp.example.com/saml/metadata")
            .withProperty("proxy.saml.roles-attribute", "groups")
            .withProperty("proxy.saml.force-authn", "true")
            .withProperty("proxy.saml.logout-method", "SAML")
            .withProperty("proxy.saml.logout-url", "/logged-out");

        SamlProviderConfig.SamlProviderRegistry registry = SamlProviderConfig.SamlProviderRegistry.load(env);

        Assertions.assertFalse(registry.isMultiIdpMode());
        Assertions.assertFalse(registry.hasMultipleProviders());
        Assertions.assertEquals(1, registry.getProviders().size());

        SamlProviderConfig cfg = registry.getDefaultProvider();
        Assertions.assertNotNull(cfg);
        Assertions.assertEquals(SAMLConfiguration.REG_ID, cfg.getId());
        Assertions.assertEquals("https://sp.example.com", cfg.getAppBaseUrl());
        Assertions.assertEquals("https://idp.example.com/metadata", cfg.getIdpMetadataUrl());
        Assertions.assertEquals("https://sp.example.com/saml/metadata", cfg.getAppEntityId());
        Assertions.assertEquals(SAMLConfiguration.DEFAULT_NAME_ATTRIBUTE, cfg.getNameAttribute());
        Assertions.assertEquals("groups", cfg.getRolesAttribute());
        Assertions.assertTrue(cfg.isForceAuthn());
        Assertions.assertEquals(SamlProviderConfig.LogoutMethod.SAML, cfg.getLogoutMethod());
        Assertions.assertEquals("/logged-out", cfg.getLogoutUrl());
    }

    @Test
    public void testMultiIdpConfigurationWithSharedDefaultsAndOverrides() {
        MockEnvironment env = new MockEnvironment()
            .withProperty("proxy.saml.app-base-url", "https://sp.example.com")
            .withProperty("proxy.saml.keystore", "/etc/saml/keystore.p12")
            .withProperty("proxy.saml.encryption-cert-name", "sp-cert")
            .withProperty("proxy.saml.encryption-cert-password", "secret")
            .withProperty("proxy.saml.logout-method", "LOCAL")
            .withProperty("proxy.saml.logout-url", "/logout-success")
            .withProperty("proxy.saml.providers[0].id", "okta")
            .withProperty("proxy.saml.providers[0].display-name", "Sign in with Okta")
            .withProperty("proxy.saml.providers[0].idp-metadata-url", "https://okta.example.com/metadata")
            .withProperty("proxy.saml.providers[0].app-entity-id", "https://sp.example.com/saml/metadata/okta")
            .withProperty("proxy.saml.providers[0].roles-attribute", "groups")
            .withProperty("proxy.saml.providers[0].username-prefix", "okta:")
            .withProperty("proxy.saml.providers[0].roles-prefix", "OKTA_")
            .withProperty("proxy.saml.providers[0].additional-roles[0]", "okta-users")
            .withProperty("proxy.saml.providers[0].hostnames[0]", "Okta.Example.com")
            .withProperty("proxy.saml.providers[1].id", "entra")
            .withProperty("proxy.saml.providers[1].idp-metadata-url", "https://entra.example.com/metadata")
            .withProperty("proxy.saml.providers[1].app-entity-id", "https://sp.example.com/saml/metadata/entra")
            .withProperty("proxy.saml.providers[1].name-attribute", SAMLConfiguration.NAME_ATTRIBUTE_NAME_ID_VALUE)
            .withProperty("proxy.saml.providers[1].force-authn", "true")
            .withProperty("proxy.saml.providers[1].logout-method", "SAML")
            .withProperty("proxy.saml.providers[1].logout-url", "/entra-bye");

        SamlProviderConfig.SamlProviderRegistry registry = SamlProviderConfig.SamlProviderRegistry.load(env);

        Assertions.assertTrue(registry.isMultiIdpMode());
        Assertions.assertTrue(registry.hasMultipleProviders());
        Assertions.assertEquals(2, registry.getProviders().size());

        SamlProviderConfig okta = registry.getProvider("okta");
        Assertions.assertNotNull(okta);
        Assertions.assertEquals("Sign in with Okta", okta.getDisplayName());
        Assertions.assertEquals("https://sp.example.com", okta.getAppBaseUrl());
        Assertions.assertEquals("/etc/saml/keystore.p12", okta.getKeystore());
        Assertions.assertEquals("secret", okta.getKeystorePassword());
        Assertions.assertFalse(okta.isForceAuthn());
        Assertions.assertEquals(SamlProviderConfig.LogoutMethod.LOCAL, okta.getLogoutMethod());
        Assertions.assertEquals("/logout-success", okta.getLogoutUrl());
        Assertions.assertEquals("okta:", okta.getUsernamePrefix());
        Assertions.assertEquals("OKTA_", okta.getRolesPrefix());
        Assertions.assertEquals(List.of("okta-users"), okta.getAdditionalRoles());
        Assertions.assertSame(okta, registry.findByHostname("okta.example.com"));

        SamlProviderConfig entra = registry.getProvider("entra");
        Assertions.assertNotNull(entra);
        Assertions.assertEquals("entra", entra.getDisplayName()); // defaults to id
        Assertions.assertEquals(SAMLConfiguration.NAME_ATTRIBUTE_NAME_ID_VALUE, entra.getNameAttribute());
        Assertions.assertTrue(entra.isForceAuthn());
        Assertions.assertEquals(SamlProviderConfig.LogoutMethod.SAML, entra.getLogoutMethod());
        Assertions.assertEquals("/entra-bye", entra.getLogoutUrl());
    }

    @Test
    public void testEnvironmentVariableBindingForContainersAndKubernetes() {
        Map<String, Object> envVars = new HashMap<>();
        envVars.put("PROXY_SAML_APP_BASE_URL", "https://sp.eks.example.com");
        envVars.put("PROXY_SAML_PROVIDERS_0_ID", "corp_idp");
        envVars.put("PROXY_SAML_PROVIDERS_0_DISPLAY_NAME", "Corporate SSO");
        envVars.put("PROXY_SAML_PROVIDERS_0_IDP_METADATA_URL", "file:///etc/saml/corp.xml");
        envVars.put("PROXY_SAML_PROVIDERS_0_APP_ENTITY_ID", "https://sp.eks.example.com/saml/metadata/corp_idp");
        envVars.put("PROXY_SAML_PROVIDERS_0_FORCE_AUTHN", "true");
        envVars.put("PROXY_SAML_PROVIDERS_0_HOSTNAMES_0", "corp.eks.example.com");

        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().replace(
            StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
            new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, envVars)
        );

        SamlProviderConfig.SamlProviderRegistry registry = SamlProviderConfig.SamlProviderRegistry.load(env);

        Assertions.assertTrue(registry.isMultiIdpMode());
        Assertions.assertEquals(1, registry.getProviders().size());
        SamlProviderConfig corp = registry.getProvider("corp_idp");
        Assertions.assertNotNull(corp);
        Assertions.assertEquals("Corporate SSO", corp.getDisplayName());
        Assertions.assertEquals("https://sp.eks.example.com", corp.getAppBaseUrl());
        Assertions.assertEquals("file:///etc/saml/corp.xml", corp.getIdpMetadataUrl());
        Assertions.assertTrue(corp.isForceAuthn());
        Assertions.assertSame(corp, registry.findByHostname("corp.eks.example.com"));
    }

    @Test
    public void testValidationErrors() {
        // Mixing legacy idp-metadata-url with providers
        MockEnvironment mixed = new MockEnvironment()
            .withProperty("proxy.saml.app-base-url", "https://sp.example.com")
            .withProperty("proxy.saml.idp-metadata-url", "https://legacy.example.com/metadata")
            .withProperty("proxy.saml.app-entity-id", "https://sp.example.com/saml/metadata")
            .withProperty("proxy.saml.providers[0].id", "okta")
            .withProperty("proxy.saml.providers[0].idp-metadata-url", "https://okta.example.com/metadata");
        Assertions.assertThrows(IllegalArgumentException.class, () -> SamlProviderConfig.SamlProviderRegistry.load(mixed));

        // Invalid provider id characters
        MockEnvironment invalidId = new MockEnvironment()
            .withProperty("proxy.saml.app-base-url", "https://sp.example.com")
            .withProperty("proxy.saml.app-entity-id", "https://sp.example.com/saml/metadata")
            .withProperty("proxy.saml.providers[0].id", "bad/id")
            .withProperty("proxy.saml.providers[0].idp-metadata-url", "https://okta.example.com/metadata");
        Assertions.assertThrows(IllegalArgumentException.class, () -> SamlProviderConfig.SamlProviderRegistry.load(invalidId));

        // Duplicate provider id
        MockEnvironment duplicateId = new MockEnvironment()
            .withProperty("proxy.saml.app-base-url", "https://sp.example.com")
            .withProperty("proxy.saml.app-entity-id", "https://sp.example.com/saml/metadata")
            .withProperty("proxy.saml.providers[0].id", "okta")
            .withProperty("proxy.saml.providers[0].idp-metadata-url", "https://okta1.example.com/metadata")
            .withProperty("proxy.saml.providers[1].id", "okta")
            .withProperty("proxy.saml.providers[1].idp-metadata-url", "https://okta2.example.com/metadata");
        Assertions.assertThrows(IllegalArgumentException.class, () -> SamlProviderConfig.SamlProviderRegistry.load(duplicateId));

        // Duplicate hostname across providers
        StandardEnvironment duplicateHost = new StandardEnvironment();
        duplicateHost.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
            "proxy.saml.app-base-url", "https://sp.example.com",
            "proxy.saml.app-entity-id", "https://sp.example.com/saml/metadata",
            "proxy.saml.providers[0].id", "okta",
            "proxy.saml.providers[0].idp-metadata-url", "https://okta.example.com/metadata",
            "proxy.saml.providers[0].hostnames[0]", "shared.example.com",
            "proxy.saml.providers[1].id", "entra",
            "proxy.saml.providers[1].idp-metadata-url", "https://entra.example.com/metadata",
            "proxy.saml.providers[1].hostnames[0]", "SHARED.example.com"
        )));
        Assertions.assertThrows(IllegalArgumentException.class, () -> SamlProviderConfig.SamlProviderRegistry.load(duplicateHost));
    }

}
