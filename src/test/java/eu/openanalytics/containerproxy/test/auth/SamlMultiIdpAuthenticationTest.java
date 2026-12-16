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
package eu.openanalytics.containerproxy.test.auth;

import eu.openanalytics.containerproxy.test.helpers.ShinyProxyInstance;
import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opensaml.core.xml.config.XMLObjectProviderRegistrySupport;
import org.opensaml.core.xml.io.MarshallerFactory;
import org.opensaml.core.xml.schema.XSString;
import org.opensaml.saml.common.SAMLVersion;
import org.opensaml.saml.saml2.core.Assertion;
import org.opensaml.saml.saml2.core.Attribute;
import org.opensaml.saml.saml2.core.AttributeStatement;
import org.opensaml.saml.saml2.core.AttributeValue;
import org.opensaml.saml.saml2.core.Audience;
import org.opensaml.saml.saml2.core.AudienceRestriction;
import org.opensaml.saml.saml2.core.AuthnContext;
import org.opensaml.saml.saml2.core.AuthnContextClassRef;
import org.opensaml.saml.saml2.core.AuthnStatement;
import org.opensaml.saml.saml2.core.Conditions;
import org.opensaml.saml.saml2.core.Issuer;
import org.opensaml.saml.saml2.core.NameID;
import org.opensaml.saml.saml2.core.Status;
import org.opensaml.saml.saml2.core.StatusCode;
import org.opensaml.saml.saml2.core.Subject;
import org.opensaml.saml.saml2.core.SubjectConfirmation;
import org.opensaml.saml.saml2.core.SubjectConfirmationData;
import org.opensaml.security.x509.BasicX509Credential;
import org.opensaml.xmlsec.signature.Signature;
import org.opensaml.xmlsec.signature.support.SignatureConstants;
import org.opensaml.xmlsec.signature.support.Signer;
import org.springframework.security.saml2.core.OpenSamlInitializationService;
import org.w3c.dom.Element;

import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.StringWriter;
import java.math.BigInteger;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

public class SamlMultiIdpAuthenticationTest {

    private static final int TEST_PORT = 7589;
    private static final String BASE_URL = "http://localhost:" + TEST_PORT;

    @TempDir
    static Path tempDir;

    private static TestIdp idp1;
    private static TestIdp idp2;
    private static Path spKeystoreFile;

    @BeforeAll
    public static void setupIdps() throws Exception {
        Security.addProvider(new BouncyCastleProvider());
        OpenSamlInitializationService.initialize();
        idp1 = createTestIdp("idp1", "https://idp1.example.test/entity", "https://idp1.example.test/sso", "https://idp1.example.test/slo");
        idp2 = createTestIdp("idp2", "https://idp2.example.test/entity", "https://idp2.example.test/sso", "https://idp2.example.test/slo");
        spKeystoreFile = createSpKeystore();
    }

    @Test
    public void testMultiIdpMetadataLoginRoutingAndSignedAssertions() throws Exception {
        Map<String, String> props = new HashMap<>();
        props.put("proxy.saml.app-base-url", BASE_URL);
        props.put("proxy.saml.keystore", spKeystoreFile.toString());
        props.put("proxy.saml.encryption-cert-name", "sp");
        props.put("proxy.saml.encryption-cert-password", "changeit");
        props.put("proxy.saml.providers[0].id", "idp1");
        props.put("proxy.saml.providers[0].display-name", "Corporate Okta");
        props.put("proxy.saml.providers[0].idp-metadata-url", idp1.metadataFile.toUri().toString());
        props.put("proxy.saml.providers[0].app-entity-id", BASE_URL + "/saml/metadata/idp1");
        props.put("proxy.saml.providers[0].name-attribute", "email");
        props.put("proxy.saml.providers[0].roles-attribute", "groups");
        props.put("proxy.saml.providers[0].username-prefix", "idp1:");
        props.put("proxy.saml.providers[0].roles-prefix", "IDP1_");
        props.put("proxy.saml.providers[0].force-authn", "false");
        props.put("proxy.saml.providers[0].logout-method", "LOCAL");
        props.put("proxy.saml.providers[0].logout-url", "/logout-success");
        props.put("proxy.saml.providers[0].hostnames[0]", "idp1.local");

        props.put("proxy.saml.providers[1].id", "idp2");
        props.put("proxy.saml.providers[1].display-name", "Partner Entra ID");
        props.put("proxy.saml.providers[1].idp-metadata-url", idp2.metadataFile.toUri().toString());
        props.put("proxy.saml.providers[1].app-entity-id", BASE_URL + "/saml/metadata/idp2");
        props.put("proxy.saml.providers[1].name-attribute", "upn");
        props.put("proxy.saml.providers[1].roles-attribute", "roles");
        props.put("proxy.saml.providers[1].additional-roles[0]", "partner");
        props.put("proxy.saml.providers[1].force-authn", "true");
        props.put("proxy.saml.providers[1].logout-method", "SAML");
        props.put("proxy.saml.providers[1].logout-url", "/logout-success");
        props.put("proxy.saml.providers[1].hostnames[0]", "idp2.local");

        try (ShinyProxyInstance inst = new ShinyProxyInstance("application-test-saml-auth.yml", TEST_PORT, "demo", props, false)) {
            OkHttpClient noRedirectClient = new OkHttpClient.Builder()
                .callTimeout(Duration.ofSeconds(30))
                .followRedirects(false)
                .build();

            // 1. Metadata endpoints per IdP + 404 for unknown/ambiguous
            try (Response resp = noRedirectClient.newCall(new Request.Builder().url(BASE_URL + "/saml/metadata/idp1").build()).execute()) {
                Assertions.assertEquals(200, resp.code());
                String body = resp.body().string();
                Assertions.assertTrue(body.contains(BASE_URL + "/saml/metadata/idp1"));
                Assertions.assertTrue(body.contains(BASE_URL + "/saml/SSO/idp1"));
                Assertions.assertTrue(body.contains(BASE_URL + "/saml/SingleLogout/idp1"));
            }
            try (Response resp = noRedirectClient.newCall(new Request.Builder().url(BASE_URL + "/saml/metadata/idp2").build()).execute()) {
                Assertions.assertEquals(200, resp.code());
                String body = resp.body().string();
                Assertions.assertTrue(body.contains(BASE_URL + "/saml/metadata/idp2"));
                Assertions.assertTrue(body.contains(BASE_URL + "/saml/SSO/idp2"));
                Assertions.assertTrue(body.contains(BASE_URL + "/saml/SingleLogout/idp2"));
            }
            try (Response resp = noRedirectClient.newCall(new Request.Builder().url(BASE_URL + "/saml/metadata/unknown").build()).execute()) {
                Assertions.assertEquals(404, resp.code());
            }
            try (Response resp = noRedirectClient.newCall(new Request.Builder().url(BASE_URL + "/saml/metadata").build()).execute()) {
                Assertions.assertEquals(404, resp.code());
            }

            // 2. /login renders chooser with both providers
            try (Response resp = noRedirectClient.newCall(new Request.Builder().url(BASE_URL + "/login").build()).execute()) {
                Assertions.assertEquals(200, resp.code());
                String html = resp.body().string();
                Assertions.assertTrue(html.contains("Corporate Okta"));
                Assertions.assertTrue(html.contains("/saml2/authenticate/idp1"));
                Assertions.assertTrue(html.contains("Partner Entra ID"));
                Assertions.assertTrue(html.contains("/saml2/authenticate/idp2"));
            }

            // 3. Direct ?idp= shortcut and hostname-based routing
            try (Response resp = noRedirectClient.newCall(new Request.Builder().url(BASE_URL + "/login?idp=idp1").build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                Assertions.assertTrue(resp.header("Location").endsWith("/saml2/authenticate/idp1"));
            }
            try (Response resp = noRedirectClient.newCall(new Request.Builder().url(BASE_URL + "/login").header("Host", "idp2.local").build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                Assertions.assertTrue(resp.header("Location").endsWith("/saml2/authenticate/idp2"));
            }

            // 4. Per-IdP AuthnRequest & ForceAuthn check
            try (Response resp = noRedirectClient.newCall(new Request.Builder().url(BASE_URL + "/saml2/authenticate/idp1").build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                String location = resp.header("Location");
                Assertions.assertNotNull(location);
                Assertions.assertTrue(location.startsWith(idp1.ssoUrl));
                String xml = decodeRedirectSamlRequest(location);
                Assertions.assertFalse(xml.contains("ForceAuthn=\"true\""), "idp1 should not set ForceAuthn=true");
            }
            try (Response resp = noRedirectClient.newCall(new Request.Builder().url(BASE_URL + "/saml2/authenticate/idp2").build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                String location = resp.header("Location");
                Assertions.assertNotNull(location);
                Assertions.assertTrue(location.startsWith(idp2.ssoUrl));
                String xml = decodeRedirectSamlRequest(location);
                Assertions.assertTrue(xml.contains("ForceAuthn=\"true\""), "idp2 should set ForceAuthn=true");
            }

            // 5. Authenticate user via signed SAML Response to /saml/SSO/idp1 + verify LOCAL logout
            OkHttpClient idp1Client = clientWithCookies();
            String idp1ResponseB64 = buildSignedSamlResponse(
                idp1,
                BASE_URL + "/saml/metadata/idp1",
                BASE_URL + "/saml/SSO/idp1",
                "alice-nid",
                Map.of("email", List.of("alice@corp.test"), "groups", List.of("scientists"))
            );
            try (Response resp = idp1Client.newCall(new Request.Builder()
                .url(BASE_URL + "/saml/SSO/idp1")
                .post(new FormBody.Builder().add("SAMLResponse", idp1ResponseB64).build())
                .build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                Assertions.assertTrue(resp.header("Location").endsWith("/auth-success"));
            }
            try (Response resp = idp1Client.newCall(new Request.Builder().url(BASE_URL + "/api/proxy").build()).execute()) {
                Assertions.assertEquals(200, resp.code());
            }
            try (Response resp = idp1Client.newCall(new Request.Builder().url(BASE_URL + "/logout").build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                Assertions.assertTrue(resp.header("Location").endsWith("/logout-success"));
            }

            // 6. Authenticate user via signed SAML Response to /saml/SSO/idp2 + verify SAML SLO triggers redirect to idp2 SLO URL
            OkHttpClient idp2Client = clientWithCookies();
            String idp2ResponseB64 = buildSignedSamlResponse(
                idp2,
                BASE_URL + "/saml/metadata/idp2",
                BASE_URL + "/saml/SSO/idp2",
                "bob-nid",
                Map.of("upn", List.of("bob@partner.test"), "roles", List.of("analysts"))
            );
            try (Response resp = idp2Client.newCall(new Request.Builder()
                .url(BASE_URL + "/saml/SSO/idp2")
                .post(new FormBody.Builder().add("SAMLResponse", idp2ResponseB64).build())
                .build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                Assertions.assertTrue(resp.header("Location").endsWith("/auth-success"));
            }
            try (Response resp = idp2Client.newCall(new Request.Builder().url(BASE_URL + "/api/proxy").build()).execute()) {
                Assertions.assertEquals(200, resp.code());
            }
            try (Response resp = idp2Client.newCall(new Request.Builder().url(BASE_URL + "/saml/logout").build()).execute()) {
                // SP-initiated SAML SLO returns either 302 (Redirect) or 200 (POST form) targeting idp2's SLO URL
                String body = resp.body().string();
                String location = resp.header("Location");
                boolean targetsIdp2Slo = (location != null && location.startsWith(idp2.sloUrl))
                    || body.contains(idp2.sloUrl);
                Assertions.assertTrue(targetsIdp2Slo, "SAML logout for idp2 user should target idp2 SLO endpoint");
            }

            // 7. Cross-IdP signature rejection: response signed by idp1 posted to /saml/SSO/idp2 must fail
            OkHttpClient crossClient = clientWithCookies();
            String forgedB64 = buildSignedSamlResponse(
                idp1,
                BASE_URL + "/saml/metadata/idp2",
                BASE_URL + "/saml/SSO/idp2",
                "mallory",
                Map.of("upn", List.of("mallory@evil.test"))
            );
            try (Response resp = crossClient.newCall(new Request.Builder()
                .url(BASE_URL + "/saml/SSO/idp2")
                .post(new FormBody.Builder().add("SAMLResponse", forgedB64).build())
                .build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                Assertions.assertTrue(resp.header("Location").endsWith("/auth-error"));
            }
        }
    }

    @Test
    public void testLegacySingleIdpBackwardCompatibility() throws Exception {
        Map<String, String> props = new HashMap<>();
        props.put("proxy.saml.app-base-url", BASE_URL);
        props.put("proxy.saml.idp-metadata-url", idp1.metadataFile.toUri().toString());
        props.put("proxy.saml.app-entity-id", BASE_URL + "/saml/metadata");
        props.put("proxy.saml.name-attribute", "email");

        try (ShinyProxyInstance inst = new ShinyProxyInstance("application-test-saml-auth.yml", TEST_PORT, "demo", props, false)) {
            OkHttpClient client = clientWithCookies();

            // /saml/metadata works at legacy path
            try (Response resp = client.newCall(new Request.Builder().url(BASE_URL + "/saml/metadata").build()).execute()) {
                Assertions.assertEquals(200, resp.code());
                String body = resp.body().string();
                Assertions.assertTrue(body.contains(BASE_URL + "/saml/SSO\""));
                Assertions.assertTrue(body.contains(BASE_URL + "/saml/SingleLogout\""));
            }

            // /login redirects directly to /saml2/authenticate/shinyproxy
            try (Response resp = client.newCall(new Request.Builder().url(BASE_URL + "/login").build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                Assertions.assertTrue(resp.header("Location").endsWith("/saml2/authenticate/shinyproxy"));
            }

            // Legacy /saml/SSO accepts signed response
            String responseB64 = buildSignedSamlResponse(
                idp1,
                BASE_URL + "/saml/metadata",
                BASE_URL + "/saml/SSO",
                "legacy-user",
                Map.of("email", List.of("legacy@corp.test"))
            );
            try (Response resp = client.newCall(new Request.Builder()
                .url(BASE_URL + "/saml/SSO")
                .post(new FormBody.Builder().add("SAMLResponse", responseB64).build())
                .build()).execute()) {
                Assertions.assertEquals(302, resp.code());
                Assertions.assertTrue(resp.header("Location").endsWith("/auth-success"));
            }
            try (Response resp = client.newCall(new Request.Builder().url(BASE_URL + "/api/proxy").build()).execute()) {
                Assertions.assertEquals(200, resp.code());
            }
        }
    }

    private static OkHttpClient clientWithCookies() {
        Map<String, List<Cookie>> store = new HashMap<>();
        return new OkHttpClient.Builder()
            .callTimeout(Duration.ofSeconds(30))
            .followRedirects(false)
            .cookieJar(new CookieJar() {
                @Override
                public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
                    store.computeIfAbsent(url.host(), k -> new ArrayList<>());
                    for (Cookie c : cookies) {
                        store.get(url.host()).removeIf(existing -> existing.name().equals(c.name()));
                        if (c.expiresAt() > System.currentTimeMillis()) {
                            store.get(url.host()).add(c);
                        }
                    }
                }

                @Override
                public List<Cookie> loadForRequest(HttpUrl url) {
                    return store.getOrDefault(url.host(), List.of());
                }
            })
            .build();
    }

    private static String decodeRedirectSamlRequest(String redirectUrl) throws Exception {
        String query = redirectUrl.substring(redirectUrl.indexOf('?') + 1);
        for (String param : query.split("&")) {
            if (param.startsWith("SAMLRequest=")) {
                String encoded = URLDecoder.decode(param.substring("SAMLRequest=".length()), StandardCharsets.UTF_8);
                byte[] compressed = Base64.getDecoder().decode(encoded);
                try (InflaterInputStream iis = new InflaterInputStream(new ByteArrayInputStream(compressed), new Inflater(true));
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    iis.transferTo(out);
                    return out.toString(StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalArgumentException("No SAMLRequest parameter in redirect URL: " + redirectUrl);
    }

    private static String buildSignedSamlResponse(TestIdp idp,
                                                  String audienceEntityId,
                                                  String acsUrl,
                                                  String nameIdValue,
                                                  Map<String, List<String>> attributes) throws Exception {
        var bf = XMLObjectProviderRegistrySupport.getBuilderFactory();
        Instant now = Instant.now();

        org.opensaml.saml.saml2.core.Response response =
            (org.opensaml.saml.saml2.core.Response) bf.ensureBuilder(org.opensaml.saml.saml2.core.Response.DEFAULT_ELEMENT_NAME)
                .buildObject(org.opensaml.saml.saml2.core.Response.DEFAULT_ELEMENT_NAME);
        response.setID("_" + UUID.randomUUID());
        response.setVersion(SAMLVersion.VERSION_20);
        response.setIssueInstant(now);
        response.setDestination(acsUrl);

        Issuer respIssuer = (Issuer) bf.ensureBuilder(Issuer.DEFAULT_ELEMENT_NAME).buildObject(Issuer.DEFAULT_ELEMENT_NAME);
        respIssuer.setValue(idp.entityId);
        response.setIssuer(respIssuer);

        Status status = (Status) bf.ensureBuilder(Status.DEFAULT_ELEMENT_NAME).buildObject(Status.DEFAULT_ELEMENT_NAME);
        StatusCode statusCode = (StatusCode) bf.ensureBuilder(StatusCode.DEFAULT_ELEMENT_NAME).buildObject(StatusCode.DEFAULT_ELEMENT_NAME);
        statusCode.setValue(StatusCode.SUCCESS);
        status.setStatusCode(statusCode);
        response.setStatus(status);

        Assertion assertion = (Assertion) bf.ensureBuilder(Assertion.DEFAULT_ELEMENT_NAME).buildObject(Assertion.DEFAULT_ELEMENT_NAME);
        assertion.setID("_" + UUID.randomUUID());
        assertion.setVersion(SAMLVersion.VERSION_20);
        assertion.setIssueInstant(now);

        Issuer assertionIssuer = (Issuer) bf.ensureBuilder(Issuer.DEFAULT_ELEMENT_NAME).buildObject(Issuer.DEFAULT_ELEMENT_NAME);
        assertionIssuer.setValue(idp.entityId);
        assertion.setIssuer(assertionIssuer);

        Subject subject = (Subject) bf.ensureBuilder(Subject.DEFAULT_ELEMENT_NAME).buildObject(Subject.DEFAULT_ELEMENT_NAME);
        NameID nameID = (NameID) bf.ensureBuilder(NameID.DEFAULT_ELEMENT_NAME).buildObject(NameID.DEFAULT_ELEMENT_NAME);
        nameID.setValue(nameIdValue);
        subject.setNameID(nameID);

        SubjectConfirmation sc = (SubjectConfirmation) bf.ensureBuilder(SubjectConfirmation.DEFAULT_ELEMENT_NAME).buildObject(SubjectConfirmation.DEFAULT_ELEMENT_NAME);
        sc.setMethod(SubjectConfirmation.METHOD_BEARER);
        SubjectConfirmationData scd = (SubjectConfirmationData) bf.ensureBuilder(SubjectConfirmationData.DEFAULT_ELEMENT_NAME).buildObject(SubjectConfirmationData.DEFAULT_ELEMENT_NAME);
        scd.setNotOnOrAfter(now.plusSeconds(300));
        scd.setRecipient(acsUrl);
        sc.setSubjectConfirmationData(scd);
        subject.getSubjectConfirmations().add(sc);
        assertion.setSubject(subject);

        Conditions conditions = (Conditions) bf.ensureBuilder(Conditions.DEFAULT_ELEMENT_NAME).buildObject(Conditions.DEFAULT_ELEMENT_NAME);
        conditions.setNotBefore(now.minusSeconds(60));
        conditions.setNotOnOrAfter(now.plusSeconds(300));
        AudienceRestriction ar = (AudienceRestriction) bf.ensureBuilder(AudienceRestriction.DEFAULT_ELEMENT_NAME).buildObject(AudienceRestriction.DEFAULT_ELEMENT_NAME);
        Audience audience = (Audience) bf.ensureBuilder(Audience.DEFAULT_ELEMENT_NAME).buildObject(Audience.DEFAULT_ELEMENT_NAME);
        audience.setURI(audienceEntityId);
        ar.getAudiences().add(audience);
        conditions.getAudienceRestrictions().add(ar);
        assertion.setConditions(conditions);

        AuthnStatement authnStatement = (AuthnStatement) bf.ensureBuilder(AuthnStatement.DEFAULT_ELEMENT_NAME).buildObject(AuthnStatement.DEFAULT_ELEMENT_NAME);
        authnStatement.setAuthnInstant(now);
        authnStatement.setSessionIndex("session-" + UUID.randomUUID());
        AuthnContext authnContext = (AuthnContext) bf.ensureBuilder(AuthnContext.DEFAULT_ELEMENT_NAME).buildObject(AuthnContext.DEFAULT_ELEMENT_NAME);
        AuthnContextClassRef classRef = (AuthnContextClassRef) bf.ensureBuilder(AuthnContextClassRef.DEFAULT_ELEMENT_NAME).buildObject(AuthnContextClassRef.DEFAULT_ELEMENT_NAME);
        classRef.setURI(AuthnContext.PASSWORD_AUTHN_CTX);
        authnContext.setAuthnContextClassRef(classRef);
        authnStatement.setAuthnContext(authnContext);
        assertion.getAuthnStatements().add(authnStatement);

        AttributeStatement attrStatement = (AttributeStatement) bf.ensureBuilder(AttributeStatement.DEFAULT_ELEMENT_NAME).buildObject(AttributeStatement.DEFAULT_ELEMENT_NAME);
        var stringBuilder = bf.ensureBuilder(XSString.TYPE_NAME);
        for (Map.Entry<String, List<String>> entry : attributes.entrySet()) {
            Attribute attr = (Attribute) bf.ensureBuilder(Attribute.DEFAULT_ELEMENT_NAME).buildObject(Attribute.DEFAULT_ELEMENT_NAME);
            attr.setName(entry.getKey());
            for (String v : entry.getValue()) {
                XSString xsVal = (XSString) stringBuilder.buildObject(AttributeValue.DEFAULT_ELEMENT_NAME, XSString.TYPE_NAME);
                xsVal.setValue(v);
                attr.getAttributeValues().add(xsVal);
            }
            attrStatement.getAttributes().add(attr);
        }
        assertion.getAttributeStatements().add(attrStatement);

        response.getAssertions().add(assertion);

        // Sign response with IdP's private key
        BasicX509Credential credential = new BasicX509Credential(idp.certificate, idp.keyPair.getPrivate());
        Signature signature = (Signature) bf.ensureBuilder(Signature.DEFAULT_ELEMENT_NAME).buildObject(Signature.DEFAULT_ELEMENT_NAME);
        signature.setSigningCredential(credential);
        signature.setSignatureAlgorithm(SignatureConstants.ALGO_ID_SIGNATURE_RSA_SHA256);
        signature.setCanonicalizationAlgorithm(SignatureConstants.ALGO_ID_C14N_EXCL_OMIT_COMMENTS);
        response.setSignature(signature);

        MarshallerFactory marshallerFactory = XMLObjectProviderRegistrySupport.getMarshallerFactory();
        Element element = marshallerFactory.ensureMarshaller(response).marshall(response);
        Signer.signObject(signature);

        StringWriter writer = new StringWriter();
        TransformerFactory.newInstance().newTransformer().transform(new DOMSource(element), new StreamResult(writer));
        return Base64.getEncoder().encodeToString(writer.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static TestIdp createTestIdp(String name, String entityId, String ssoUrl, String sloUrl) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();

        Instant now = Instant.now();
        X500Name dn = new X500Name("CN=" + name + ".example.test");
        X509v3CertificateBuilder certBuilder = new JcaX509v3CertificateBuilder(
            dn,
            BigInteger.valueOf(System.nanoTime()),
            Date.from(now.minusSeconds(60)),
            Date.from(now.plusSeconds(86400)),
            dn,
            kp.getPublic()
        );
        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA").setProvider("BC").build(kp.getPrivate());
        X509Certificate cert = new JcaX509CertificateConverter().setProvider("BC").getCertificate(certBuilder.build(signer));
        String certB64 = Base64.getEncoder().encodeToString(cert.getEncoded());

        String metadataXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <md:EntityDescriptor xmlns:md="urn:oasis:names:tc:SAML:2.0:metadata"
                                 xmlns:ds="http://www.w3.org/2000/09/xmldsig#"
                                 entityID="%s">
                <md:IDPSSODescriptor protocolSupportEnumeration="urn:oasis:names:tc:SAML:2.0:protocol">
                    <md:KeyDescriptor use="signing">
                        <ds:KeyInfo>
                            <ds:X509Data>
                                <ds:X509Certificate>%s</ds:X509Certificate>
                            </ds:X509Data>
                        </ds:KeyInfo>
                    </md:KeyDescriptor>
                    <md:SingleLogoutService Binding="urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST"
                                            Location="%s"/>
                    <md:SingleSignOnService Binding="urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect"
                                            Location="%s"/>
                </md:IDPSSODescriptor>
            </md:EntityDescriptor>
            """.formatted(entityId, certB64, sloUrl, ssoUrl);

        Path file = tempDir.resolve(name + "-metadata.xml");
        Files.writeString(file, metadataXml, StandardCharsets.UTF_8);
        return new TestIdp(entityId, ssoUrl, sloUrl, kp, cert, file);
    }

    private static Path createSpKeystore() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();

        Instant now = Instant.now();
        X500Name dn = new X500Name("CN=sp.example.test");
        X509v3CertificateBuilder certBuilder = new JcaX509v3CertificateBuilder(
            dn,
            BigInteger.valueOf(System.nanoTime()),
            Date.from(now.minusSeconds(60)),
            Date.from(now.plusSeconds(86400)),
            dn,
            kp.getPublic()
        );
        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA").setProvider("BC").build(kp.getPrivate());
        X509Certificate cert = new JcaX509CertificateConverter().setProvider("BC").getCertificate(certBuilder.build(signer));

        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry("sp", kp.getPrivate(), "changeit".toCharArray(), new Certificate[]{cert});

        Path ksPath = tempDir.resolve("sp-keystore.p12");
        try (OutputStream os = Files.newOutputStream(ksPath)) {
            ks.store(os, "changeit".toCharArray());
        }
        return ksPath;
    }

    private record TestIdp(String entityId, String ssoUrl, String sloUrl, KeyPair keyPair, X509Certificate certificate, Path metadataFile) {
    }

}
