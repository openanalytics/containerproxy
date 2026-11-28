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

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.DEFAULT_NAME_ATTRIBUTE;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_APP_ENTITY_ID;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_BASE_URL;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_ENCRYPTION_CERT_NAME;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_ENCRYPTION_CERT_PASSWORD;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_ENCRYPTION_KEYSTORE_PASSWORD;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_FORCE_AUTHN;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_KEYSTORE;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_LOG_ATTRIBUTES;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_METADATA_URL;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_NAME_ATTRIBUTE;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_PROVIDERS;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_ROLES_ATTRIBUTE;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_ROLES_PREFIX;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_SAML_LOGOUT_METHOD;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_SUCCESS_LOGOUT_URL;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.PROP_USERNAME_PREFIX;
import static eu.openanalytics.containerproxy.auth.impl.saml.SAMLConfiguration.REG_ID;

public class SamlProviderConfig {

    private static final Pattern VALID_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]+$");

    private final String id;
    private final String displayName;
    private final String appBaseUrl;
    private final String idpMetadataUrl;
    private final String appEntityId;
    private final String nameAttribute;
    private final String rolesAttribute;
    private final boolean logAttributes;
    private final boolean forceAuthn;
    private final LogoutMethod logoutMethod;
    private final String logoutUrl;
    private final String keystore;
    private final String encryptionCertName;
    private final String encryptionCertPassword;
    private final String keystorePassword;
    private final String usernamePrefix;
    private final String rolesPrefix;
    private final List<String> additionalRoles;
    private final List<String> hostnames;

    public SamlProviderConfig(String id,
                              String displayName,
                              String appBaseUrl,
                              String idpMetadataUrl,
                              String appEntityId,
                              String nameAttribute,
                              String rolesAttribute,
                              boolean logAttributes,
                              boolean forceAuthn,
                              LogoutMethod logoutMethod,
                              String logoutUrl,
                              String keystore,
                              String encryptionCertName,
                              String encryptionCertPassword,
                              String keystorePassword,
                              String usernamePrefix,
                              String rolesPrefix,
                              List<String> additionalRoles,
                              List<String> hostnames) {
        this.id = id;
        this.displayName = displayName;
        this.appBaseUrl = appBaseUrl;
        this.idpMetadataUrl = idpMetadataUrl;
        this.appEntityId = appEntityId;
        this.nameAttribute = nameAttribute;
        this.rolesAttribute = rolesAttribute;
        this.logAttributes = logAttributes;
        this.forceAuthn = forceAuthn;
        this.logoutMethod = logoutMethod;
        this.logoutUrl = logoutUrl;
        this.keystore = keystore;
        this.encryptionCertName = encryptionCertName;
        this.encryptionCertPassword = encryptionCertPassword;
        this.keystorePassword = keystorePassword;
        this.usernamePrefix = usernamePrefix;
        this.rolesPrefix = rolesPrefix;
        this.additionalRoles = Collections.unmodifiableList(additionalRoles);
        this.hostnames = Collections.unmodifiableList(hostnames);
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getAppBaseUrl() {
        return appBaseUrl;
    }

    public String getIdpMetadataUrl() {
        return idpMetadataUrl;
    }

    public String getAppEntityId() {
        return appEntityId;
    }

    public String getNameAttribute() {
        return nameAttribute;
    }

    public String getRolesAttribute() {
        return rolesAttribute;
    }

    public boolean isLogAttributes() {
        return logAttributes;
    }

    public boolean isForceAuthn() {
        return forceAuthn;
    }

    public LogoutMethod getLogoutMethod() {
        return logoutMethod;
    }

    public String getLogoutUrl() {
        return logoutUrl;
    }

    public String getKeystore() {
        return keystore;
    }

    public String getEncryptionCertName() {
        return encryptionCertName;
    }

    public String getEncryptionCertPassword() {
        return encryptionCertPassword;
    }

    public String getKeystorePassword() {
        return keystorePassword;
    }

    public String getUsernamePrefix() {
        return usernamePrefix;
    }

    public String getRolesPrefix() {
        return rolesPrefix;
    }

    public List<String> getAdditionalRoles() {
        return additionalRoles;
    }

    public List<String> getHostnames() {
        return hostnames;
    }

    public enum LogoutMethod {
        LOCAL,
        SAML
    }

    public static class SamlProviderRegistry {

        private final boolean multiIdpMode;
        private final List<SamlProviderConfig> providers;
        private final Map<String, SamlProviderConfig> byId;
        private final Map<String, SamlProviderConfig> byHostname;

        public SamlProviderRegistry(boolean multiIdpMode, List<SamlProviderConfig> providers) {
            this.multiIdpMode = multiIdpMode;
            this.providers = Collections.unmodifiableList(new ArrayList<>(providers));

            Map<String, SamlProviderConfig> idMap = new LinkedHashMap<>();
            Map<String, SamlProviderConfig> hostMap = new HashMap<>();
            for (SamlProviderConfig provider : providers) {
                if (idMap.put(provider.getId(), provider) != null) {
                    throw new IllegalArgumentException(
                        String.format("[SAML] Configuration error: duplicate provider id '%s'", provider.getId())
                    );
                }
                for (String host : provider.getHostnames()) {
                    String normalizedHost = host.toLowerCase(Locale.ROOT);
                    SamlProviderConfig existing = hostMap.put(normalizedHost, provider);
                    if (existing != null && !existing.getId().equals(provider.getId())) {
                        throw new IllegalArgumentException(
                            String.format("[SAML] Configuration error: hostname '%s' is assigned to both provider '%s' and '%s'",
                                normalizedHost, existing.getId(), provider.getId())
                        );
                    }
                }
            }
            this.byId = Collections.unmodifiableMap(idMap);
            this.byHostname = Collections.unmodifiableMap(hostMap);
        }

        public static SamlProviderRegistry load(Environment environment) {
            Binder binder = Binder.get(environment);
            List<RawProviderProperties> rawProviders = binder
                .bind(PROP_PROVIDERS, Bindable.listOf(RawProviderProperties.class))
                .orElse(Collections.emptyList());

            String globalBaseUrl = bindString(binder, environment, PROP_BASE_URL, null);
            String globalMetadataUrl = bindString(binder, environment, PROP_METADATA_URL, null);
            String globalEntityId = bindString(binder, environment, PROP_APP_ENTITY_ID, null);
            String globalNameAttribute = bindString(binder, environment, PROP_NAME_ATTRIBUTE, DEFAULT_NAME_ATTRIBUTE);
            String globalRolesAttribute = bindString(binder, environment, PROP_ROLES_ATTRIBUTE, null);
            boolean globalLogAttributes = bindBoolean(binder, environment, PROP_LOG_ATTRIBUTES, false);
            boolean globalForceAuthn = bindBoolean(binder, environment, PROP_FORCE_AUTHN, false);
            LogoutMethod globalLogoutMethod = binder.bind(PROP_SAML_LOGOUT_METHOD, LogoutMethod.class)
                .orElseGet(() -> environment.getProperty(PROP_SAML_LOGOUT_METHOD, LogoutMethod.class, LogoutMethod.LOCAL));
            String globalLogoutUrl = normalizeLogoutUrl(bindString(binder, environment, PROP_SUCCESS_LOGOUT_URL, null));
            String globalKeystore = bindString(binder, environment, PROP_KEYSTORE, null);
            String globalCertName = bindString(binder, environment, PROP_ENCRYPTION_CERT_NAME, null);
            String globalCertPassword = bindString(binder, environment, PROP_ENCRYPTION_CERT_PASSWORD, null);
            String globalKeystorePassword = bindString(binder, environment, PROP_ENCRYPTION_KEYSTORE_PASSWORD, null);
            String globalUsernamePrefix = bindString(binder, environment, PROP_USERNAME_PREFIX, "");
            String globalRolesPrefix = bindString(binder, environment, PROP_ROLES_PREFIX, "");

            if (!rawProviders.isEmpty()) {
                if (isNotBlank(globalMetadataUrl)) {
                    throw new IllegalArgumentException(
                        "[SAML] Configuration error: cannot configure both " + PROP_METADATA_URL + " and " + PROP_PROVIDERS
                    );
                }

                List<SamlProviderConfig> configs = new ArrayList<>();
                for (int i = 0; i < rawProviders.size(); i++) {
                    RawProviderProperties raw = rawProviders.get(i);
                    if (raw == null) {
                        throw new IllegalArgumentException(
                            String.format("[SAML] Configuration error: empty entry at %s[%d]", PROP_PROVIDERS, i)
                        );
                    }

                    String id = trimToNull(raw.getId());
                    if (id == null) {
                        throw new IllegalArgumentException(
                            String.format("[SAML] Configuration error: missing property %s[%d].id", PROP_PROVIDERS, i)
                        );
                    }
                    if (!VALID_ID_PATTERN.matcher(id).matches()) {
                        throw new IllegalArgumentException(
                            String.format("[SAML] Configuration error: invalid provider id '%s' at %s[%d].id (allowed characters: a-z, A-Z, 0-9, '_', '-')",
                                id, PROP_PROVIDERS, i)
                        );
                    }

                    String baseUrl = firstNonBlank(raw.getAppBaseUrl(), globalBaseUrl);
                    if (baseUrl == null) {
                        throw new IllegalArgumentException(
                            String.format("[SAML] Configuration error: missing app-base-url for provider '%s' (set %s[%d].app-base-url or %s)",
                                id, PROP_PROVIDERS, i, PROP_BASE_URL)
                        );
                    }

                    String metadataUrl = trimToNull(raw.getIdpMetadataUrl());
                    if (metadataUrl == null) {
                        throw new IllegalArgumentException(
                            String.format("[SAML] Configuration error: missing property %s[%d].idp-metadata-url for provider '%s'",
                                PROP_PROVIDERS, i, id)
                        );
                    }

                    String entityId = firstNonBlank(raw.getAppEntityId(), globalEntityId);
                    if (entityId == null) {
                        throw new IllegalArgumentException(
                            String.format("[SAML] Configuration error: missing app-entity-id for provider '%s' (set %s[%d].app-entity-id or %s)",
                                id, PROP_PROVIDERS, i, PROP_APP_ENTITY_ID)
                        );
                    }

                    String displayName = firstNonBlank(raw.getDisplayName(), id);
                    String nameAttribute = firstNonBlank(raw.getNameAttribute(), globalNameAttribute);
                    String rolesAttribute = firstNonBlank(raw.getRolesAttribute(), globalRolesAttribute);
                    boolean logAttributes = raw.getLogAttributes() != null ? raw.getLogAttributes() : globalLogAttributes;
                    boolean forceAuthn = raw.getForceAuthn() != null ? raw.getForceAuthn() : globalForceAuthn;
                    LogoutMethod logoutMethod = raw.getLogoutMethod() != null ? raw.getLogoutMethod() : globalLogoutMethod;
                    String logoutUrl = isNotBlank(raw.getLogoutUrl()) ? raw.getLogoutUrl().trim() : globalLogoutUrl;

                    String keystore = firstNonBlank(raw.getKeystore(), globalKeystore);
                    String certName = firstNonBlank(raw.getEncryptionCertName(), globalCertName);
                    String certPassword = firstNonBlank(raw.getEncryptionCertPassword(), globalCertPassword);
                    String keystorePassword = firstNonBlank(raw.getKeystorePassword(), globalKeystorePassword, certPassword);

                    String usernamePrefix = raw.getUsernamePrefix() != null ? raw.getUsernamePrefix() : globalUsernamePrefix;
                    String rolesPrefix = raw.getRolesPrefix() != null ? raw.getRolesPrefix() : globalRolesPrefix;

                    List<String> additionalRoles = cleanList(raw.getAdditionalRoles());
                    List<String> hostnames = cleanList(raw.getHostnames());

                    configs.add(new SamlProviderConfig(
                        id,
                        displayName,
                        baseUrl,
                        metadataUrl,
                        entityId,
                        nameAttribute,
                        rolesAttribute,
                        logAttributes,
                        forceAuthn,
                        logoutMethod,
                        logoutUrl,
                        keystore,
                        certName,
                        certPassword,
                        keystorePassword,
                        usernamePrefix,
                        rolesPrefix,
                        additionalRoles,
                        hostnames
                    ));
                }

                return new SamlProviderRegistry(true, configs);
            }

            // Legacy single-IdP mode
            if (globalBaseUrl == null) {
                throw new IllegalArgumentException("[SAML] Configuration error, missing property " + PROP_BASE_URL);
            }
            if (globalMetadataUrl == null) {
                throw new IllegalArgumentException("[SAML] Configuration error, missing property " + PROP_METADATA_URL);
            }
            if (globalEntityId == null) {
                throw new IllegalArgumentException("[SAML] Configuration error, missing property " + PROP_APP_ENTITY_ID);
            }

            SamlProviderConfig legacyConfig = new SamlProviderConfig(
                REG_ID,
                REG_ID,
                globalBaseUrl,
                globalMetadataUrl,
                globalEntityId,
                globalNameAttribute,
                globalRolesAttribute,
                globalLogAttributes,
                globalForceAuthn,
                globalLogoutMethod,
                globalLogoutUrl,
                globalKeystore,
                globalCertName,
                globalCertPassword,
                firstNonBlank(globalKeystorePassword, globalCertPassword),
                globalUsernamePrefix,
                globalRolesPrefix,
                Collections.emptyList(),
                Collections.emptyList()
            );

            return new SamlProviderRegistry(false, List.of(legacyConfig));
        }

        public boolean isMultiIdpMode() {
            return multiIdpMode;
        }

        public boolean hasMultipleProviders() {
            return providers.size() > 1;
        }

        public List<SamlProviderConfig> getProviders() {
            return providers;
        }

        public SamlProviderConfig getProvider(String id) {
            if (id == null) {
                return null;
            }
            return byId.get(id);
        }

        public SamlProviderConfig getDefaultProvider() {
            if (providers.size() == 1) {
                return providers.getFirst();
            }
            return byId.get(REG_ID);
        }

        public SamlProviderConfig findByHostname(String hostname) {
            if (hostname == null) {
                return null;
            }
            return byHostname.get(hostname.trim().toLowerCase(Locale.ROOT));
        }
    }

    public static class RawProviderProperties {

        private String id;
        private String displayName;
        private String appBaseUrl;
        private String idpMetadataUrl;
        private String appEntityId;
        private String nameAttribute;
        private String rolesAttribute;
        private Boolean logAttributes;
        private Boolean forceAuthn;
        private LogoutMethod logoutMethod;
        private String logoutUrl;
        private String keystore;
        private String encryptionCertName;
        private String encryptionCertPassword;
        private String keystorePassword;
        private String usernamePrefix;
        private String rolesPrefix;
        private List<String> additionalRoles;
        private List<String> hostnames;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getDisplayName() {
            return displayName;
        }

        public void setDisplayName(String displayName) {
            this.displayName = displayName;
        }

        public String getAppBaseUrl() {
            return appBaseUrl;
        }

        public void setAppBaseUrl(String appBaseUrl) {
            this.appBaseUrl = appBaseUrl;
        }

        public String getIdpMetadataUrl() {
            return idpMetadataUrl;
        }

        public void setIdpMetadataUrl(String idpMetadataUrl) {
            this.idpMetadataUrl = idpMetadataUrl;
        }

        public String getAppEntityId() {
            return appEntityId;
        }

        public void setAppEntityId(String appEntityId) {
            this.appEntityId = appEntityId;
        }

        public String getNameAttribute() {
            return nameAttribute;
        }

        public void setNameAttribute(String nameAttribute) {
            this.nameAttribute = nameAttribute;
        }

        public String getRolesAttribute() {
            return rolesAttribute;
        }

        public void setRolesAttribute(String rolesAttribute) {
            this.rolesAttribute = rolesAttribute;
        }

        public Boolean getLogAttributes() {
            return logAttributes;
        }

        public void setLogAttributes(Boolean logAttributes) {
            this.logAttributes = logAttributes;
        }

        public Boolean getForceAuthn() {
            return forceAuthn;
        }

        public void setForceAuthn(Boolean forceAuthn) {
            this.forceAuthn = forceAuthn;
        }

        public LogoutMethod getLogoutMethod() {
            return logoutMethod;
        }

        public void setLogoutMethod(LogoutMethod logoutMethod) {
            this.logoutMethod = logoutMethod;
        }

        public String getLogoutUrl() {
            return logoutUrl;
        }

        public void setLogoutUrl(String logoutUrl) {
            this.logoutUrl = logoutUrl;
        }

        public String getKeystore() {
            return keystore;
        }

        public void setKeystore(String keystore) {
            this.keystore = keystore;
        }

        public String getEncryptionCertName() {
            return encryptionCertName;
        }

        public void setEncryptionCertName(String encryptionCertName) {
            this.encryptionCertName = encryptionCertName;
        }

        public String getEncryptionCertPassword() {
            return encryptionCertPassword;
        }

        public void setEncryptionCertPassword(String encryptionCertPassword) {
            this.encryptionCertPassword = encryptionCertPassword;
        }

        public String getKeystorePassword() {
            return keystorePassword;
        }

        public void setKeystorePassword(String keystorePassword) {
            this.keystorePassword = keystorePassword;
        }

        public String getUsernamePrefix() {
            return usernamePrefix;
        }

        public void setUsernamePrefix(String usernamePrefix) {
            this.usernamePrefix = usernamePrefix;
        }

        public String getRolesPrefix() {
            return rolesPrefix;
        }

        public void setRolesPrefix(String rolesPrefix) {
            this.rolesPrefix = rolesPrefix;
        }

        public List<String> getAdditionalRoles() {
            return additionalRoles;
        }

        public void setAdditionalRoles(List<String> additionalRoles) {
            this.additionalRoles = additionalRoles;
        }

        public List<String> getHostnames() {
            return hostnames;
        }

        public void setHostnames(List<String> hostnames) {
            this.hostnames = hostnames;
        }
    }

    private static String bindString(Binder binder, Environment environment, String name, String defaultValue) {
        return binder.bind(name, String.class)
            .orElseGet(() -> environment.getProperty(name, defaultValue));
    }

    private static boolean bindBoolean(Binder binder, Environment environment, String name, boolean defaultValue) {
        return binder.bind(name, Boolean.class)
            .orElseGet(() -> environment.getProperty(name, Boolean.class, defaultValue));
    }

    private static String normalizeLogoutUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            return "/";
        }
        return url.trim();
    }

    private static boolean isNotBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            String trimmed = trimToNull(value);
            if (trimmed != null) {
                return trimmed;
            }
        }
        return null;
    }

    private static List<String> cleanList(List<String> items) {
        if (items == null || items.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> cleaned = new ArrayList<>();
        for (String item : items) {
            String trimmed = trimToNull(item);
            if (trimmed != null) {
                cleaned.add(trimmed);
            }
        }
        return cleaned;
    }

}
