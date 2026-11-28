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

import eu.openanalytics.containerproxy.auth.impl.saml.ResponseAuthenticationConverter;
import eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration;
import eu.openanalytics.containerproxy.auth.impl.saml.SamlProviderConfig;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opensaml.core.xml.config.XMLObjectProviderRegistrySupport;
import org.opensaml.core.xml.schema.XSString;
import org.opensaml.saml.saml2.core.Assertion;
import org.opensaml.saml.saml2.core.Attribute;
import org.opensaml.saml.saml2.core.AttributeStatement;
import org.opensaml.saml.saml2.core.AuthnStatement;
import org.opensaml.saml.saml2.core.NameID;
import org.opensaml.saml.saml2.core.Response;
import org.opensaml.saml.saml2.core.Subject;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.saml2.core.OpenSamlInitializationService;
import org.springframework.security.saml2.provider.service.authentication.OpenSaml5AuthenticationProvider;
import org.springframework.security.saml2.provider.service.authentication.Saml2Authentication;
import org.springframework.security.saml2.provider.service.authentication.Saml2AuthenticationToken;
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistration;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class TestSamlResponseAuthenticationConverter {

    @BeforeAll
    public static void initOpenSaml() {
        OpenSamlInitializationService.initialize();
    }

    @Test
    public void testPerIdpAttributeMappingPrefixesAndSerialization() throws Exception {
        MockEnvironment env = new MockEnvironment()
            .withProperty("proxy.saml.app-base-url", "https://sp.example.com")
            .withProperty("proxy.saml.providers[0].id", "okta")
            .withProperty("proxy.saml.providers[0].idp-metadata-url", "https://okta.example.com/metadata")
            .withProperty("proxy.saml.providers[0].app-entity-id", "https://sp.example.com/saml/metadata/okta")
            .withProperty("proxy.saml.providers[0].name-attribute", "email")
            .withProperty("proxy.saml.providers[0].roles-attribute", "groups")
            .withProperty("proxy.saml.providers[0].username-prefix", "okta:")
            .withProperty("proxy.saml.providers[0].roles-prefix", "OKTA_")
            .withProperty("proxy.saml.providers[0].additional-roles[0]", "idp-okta")
            .withProperty("proxy.saml.providers[1].id", "entra")
            .withProperty("proxy.saml.providers[1].idp-metadata-url", "https://entra.example.com/metadata")
            .withProperty("proxy.saml.providers[1].app-entity-id", "https://sp.example.com/saml/metadata/entra")
            .withProperty("proxy.saml.providers[1].name-attribute", SAMLConfiguration.NAME_ATTRIBUTE_NAME_ID_VALUE)
            .withProperty("proxy.saml.providers[1].roles-attribute", "roles")
            .withProperty("proxy.saml.providers[1].additional-roles[0]", "ROLE_ENTRA_USER");

        SamlProviderConfig.SamlProviderRegistry registry = SamlProviderConfig.SamlProviderRegistry.load(env);
        ResponseAuthenticationConverter converter = new ResponseAuthenticationConverter(registry);

        // Convert response from Okta
        Response oktaResponse = buildResponse(
            "alice-nameid",
            "session-okta-1",
            Map.of(
                "email", List.of("alice@corp.com"),
                "groups", List.of("scientists", "ROLE_admins")
            )
        );
        RelyingPartyRegistration oktaReg = dummyRegistration("okta");
        Saml2AuthenticationToken oktaToken = new Saml2AuthenticationToken(oktaReg, "<saml/>");
        AbstractAuthenticationToken oktaAuth = converter.convert(mockResponseToken(oktaResponse, oktaToken));

        Assertions.assertInstanceOf(Saml2Authentication.class, oktaAuth);
        Assertions.assertEquals("okta:alice@corp.com", oktaAuth.getName());
        ResponseAuthenticationConverter.Saml2AuthenticatedPrincipal oktaPrincipal =
            (ResponseAuthenticationConverter.Saml2AuthenticatedPrincipal) oktaAuth.getPrincipal();
        Assertions.assertEquals("alice-nameid", oktaPrincipal.getNameId());
        Assertions.assertEquals("okta", oktaPrincipal.getRelyingPartyRegistrationId());
        Assertions.assertEquals(List.of("session-okta-1"), oktaPrincipal.getSessionIndexes());

        Set<String> oktaRoles = oktaAuth.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        Assertions.assertEquals(Set.of("ROLE_OKTA_scientists", "ROLE_OKTA_admins", "ROLE_idp-okta"), oktaRoles);

        // Verify Java serialization (required for Redis Spring Session in EKS / HA)
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(oktaAuth);
        }
        Saml2Authentication deserialized;
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            deserialized = (Saml2Authentication) ois.readObject();
        }
        ResponseAuthenticationConverter.Saml2AuthenticatedPrincipal deserializedPrincipal =
            (ResponseAuthenticationConverter.Saml2AuthenticatedPrincipal) deserialized.getPrincipal();
        Assertions.assertEquals("okta:alice@corp.com", deserialized.getName());
        Assertions.assertEquals("okta", deserializedPrincipal.getRelyingPartyRegistrationId());
        Assertions.assertEquals("alice-nameid", deserializedPrincipal.getNameId());
        Assertions.assertEquals(List.of("session-okta-1"), deserializedPrincipal.getSessionIndexes());

        // Convert response from Entra using NameID and different roles attribute
        Response entraResponse = buildResponse(
            "bob@partner.com",
            "session-entra-9",
            Map.of("roles", List.of("analysts"))
        );
        RelyingPartyRegistration entraReg = dummyRegistration("entra");
        Saml2AuthenticationToken entraToken = new Saml2AuthenticationToken(entraReg, "<saml/>");
        AbstractAuthenticationToken entraAuth = converter.convert(mockResponseToken(entraResponse, entraToken));

        Assertions.assertEquals("bob@partner.com", entraAuth.getName());
        ResponseAuthenticationConverter.Saml2AuthenticatedPrincipal entraPrincipal =
            (ResponseAuthenticationConverter.Saml2AuthenticatedPrincipal) entraAuth.getPrincipal();
        Assertions.assertEquals("entra", entraPrincipal.getRelyingPartyRegistrationId());
        Assertions.assertEquals(List.of("session-entra-9"), entraPrincipal.getSessionIndexes());
        Set<String> entraRoles = entraAuth.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        Assertions.assertEquals(Set.of("ROLE_analysts", "ROLE_ENTRA_USER"), entraRoles);
    }

    private RelyingPartyRegistration dummyRegistration(String id) {
        return RelyingPartyRegistration.withRegistrationId(id)
            .entityId("https://sp.example.com/saml/metadata/" + id)
            .assertionConsumerServiceLocation("https://sp.example.com/saml/SSO/" + id)
            .assertingPartyMetadata(party -> party
                .entityId("https://idp.example.com/" + id)
                .singleSignOnServiceLocation("https://idp.example.com/" + id + "/sso")
                .wantAuthnRequestsSigned(false))
            .build();
    }

    private Response buildResponse(String nameIdValue, String sessionIndex, Map<String, List<String>> attributes) {
        var bf = XMLObjectProviderRegistrySupport.getBuilderFactory();
        Response response = (Response) bf.ensureBuilder(Response.DEFAULT_ELEMENT_NAME).buildObject(Response.DEFAULT_ELEMENT_NAME);
        Assertion assertion = (Assertion) bf.ensureBuilder(Assertion.DEFAULT_ELEMENT_NAME).buildObject(Assertion.DEFAULT_ELEMENT_NAME);

        Subject subject = (Subject) bf.ensureBuilder(Subject.DEFAULT_ELEMENT_NAME).buildObject(Subject.DEFAULT_ELEMENT_NAME);
        NameID nameID = (NameID) bf.ensureBuilder(NameID.DEFAULT_ELEMENT_NAME).buildObject(NameID.DEFAULT_ELEMENT_NAME);
        nameID.setValue(nameIdValue);
        subject.setNameID(nameID);
        assertion.setSubject(subject);

        AuthnStatement authnStatement = (AuthnStatement) bf.ensureBuilder(AuthnStatement.DEFAULT_ELEMENT_NAME).buildObject(AuthnStatement.DEFAULT_ELEMENT_NAME);
        authnStatement.setSessionIndex(sessionIndex);
        assertion.getAuthnStatements().add(authnStatement);

        AttributeStatement attrStatement = (AttributeStatement) bf.ensureBuilder(AttributeStatement.DEFAULT_ELEMENT_NAME).buildObject(AttributeStatement.DEFAULT_ELEMENT_NAME);
        var stringBuilder = bf.ensureBuilder(XSString.TYPE_NAME);
        for (Map.Entry<String, List<String>> entry : attributes.entrySet()) {
            Attribute attr = (Attribute) bf.ensureBuilder(Attribute.DEFAULT_ELEMENT_NAME).buildObject(Attribute.DEFAULT_ELEMENT_NAME);
            attr.setName(entry.getKey());
            for (String v : entry.getValue()) {
                XSString xsVal = (XSString) stringBuilder.buildObject(org.opensaml.saml.saml2.core.AttributeValue.DEFAULT_ELEMENT_NAME, XSString.TYPE_NAME);
                xsVal.setValue(v);
                attr.getAttributeValues().add(xsVal);
            }
            attrStatement.getAttributes().add(attr);
        }
        assertion.getAttributeStatements().add(attrStatement);
        response.getAssertions().add(assertion);
        return response;
    }

    private OpenSaml5AuthenticationProvider.ResponseToken mockResponseToken(Response response, Saml2AuthenticationToken token) throws Exception {
        var ctor = OpenSaml5AuthenticationProvider.ResponseToken.class
            .getDeclaredConstructor(Response.class, Saml2AuthenticationToken.class);
        ctor.setAccessible(true);
        return ctor.newInstance(response, token);
    }

}
