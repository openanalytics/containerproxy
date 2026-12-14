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

import eu.openanalytics.containerproxy.ContainerProxyApplication;
import eu.openanalytics.containerproxy.auth.IAuthenticationBackend;
import eu.openanalytics.containerproxy.model.runtime.AllowedParametersForUser;
import eu.openanalytics.containerproxy.model.runtime.ParameterNames;
import eu.openanalytics.containerproxy.model.runtime.ParameterValues;
import eu.openanalytics.containerproxy.model.spec.ProxySpec;
import eu.openanalytics.containerproxy.service.AccessControlEvaluationService;
import eu.openanalytics.containerproxy.service.InvalidParametersException;
import eu.openanalytics.containerproxy.service.ParametersService;
import eu.openanalytics.containerproxy.service.UserService;
import eu.openanalytics.containerproxy.spec.IProxySpecProvider;
import eu.openanalytics.containerproxy.spec.expression.SpecExpressionResolver;
import eu.openanalytics.containerproxy.test.helpers.PropertyOverrideContextInitializer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.data.util.Pair;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = {ContainerProxyApplication.class})
@ContextConfiguration(initializers = PropertyOverrideContextInitializer.class)
@ExtendWith(SpringExtension.class)
@ActiveProfiles("parameters")
public class TestParameterServiceAccessControl {

    private ParametersService parametersService;
    private IAuthenticationBackend authBackend;

    @Inject
    private IProxySpecProvider proxySpecProvider;

    @Inject
    private ObjectMapper objectMapper;

    @Inject
    private Environment environment;

    private UserService userService;

    @PostConstruct
    public void init() {
        authBackend = mock(IAuthenticationBackend.class);
        userService = mock(UserService.class);
        SpecExpressionResolver specExpressionResolver = new SpecExpressionResolver(new GenericApplicationContext());
        AccessControlEvaluationService accessControlEvaluationService = new AccessControlEvaluationService(authBackend, userService, specExpressionResolver, environment);

        parametersService = new ParametersService(proxySpecProvider, accessControlEvaluationService, objectMapper, specExpressionResolver);
    }

    private Authentication authWithGroups(String... groups) {
        Authentication auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("thomas");
        List<SimpleGrantedAuthority> authorities = Arrays.stream(groups).map(g -> new SimpleGrantedAuthority("ROLE_" + g)).toList();
        when(auth.getAuthorities()).thenReturn((Collection) authorities);
        return auth;
    }

    @Test
    public void testValuesExpression() throws InvalidParametersException {
        ProxySpec spec = proxySpecProvider.getSpec("values-expression");
        Authentication auth = authWithGroups("PROJECT_ALPHA", "OTHER", "PROJECT_BETA");

        AllowedParametersForUser allowed = parametersService.calculateAllowedParametersForUser(auth, spec, null);

        Assertions.assertEquals(Arrays.asList("alpha", "beta"), allowed.getValues().get("project"));
        Assertions.assertEquals(List.of("Small"), allowed.getValues().get("size"));
        Assertions.assertEquals(2, allowed.getAllowedCombinations().size());

        Assertions.assertTrue(parametersService.parseAndValidateRequest(auth, spec, Map.of("project", "beta", "size", "Small")).isPresent());

        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, Map.of("project", "gamma", "size", "Small")),
            "Provided parameter values are not allowed");
        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, Map.of("project", "beta", "size", "Large")),
            "Provided parameter values are not allowed");
    }

    @Test
    public void testValuesExpressionWithAccessControl() throws InvalidParametersException {
        ProxySpec spec = proxySpecProvider.getSpec("values-expression");
        Authentication auth = authWithGroups("PROJECT_ALPHA", "PROJECT_BETA");
        when(userService.isMember(auth, "large")).thenReturn(true);

        AllowedParametersForUser allowed = parametersService.calculateAllowedParametersForUser(auth, spec, null);

        Assertions.assertEquals(Arrays.asList("Small", "Large"), allowed.getValues().get("size"));
        Assertions.assertEquals(4, allowed.getAllowedCombinations().size());
        Assertions.assertTrue(parametersService.parseAndValidateRequest(auth, spec, Map.of("project", "beta", "size", "Large")).isPresent());
    }

    @Test
    public void testValuesExpressionWithoutValues() {
        ProxySpec spec = proxySpecProvider.getSpec("values-expression");
        Authentication auth = authWithGroups("OTHER");

        AllowedParametersForUser allowed = parametersService.calculateAllowedParametersForUser(auth, spec, null);

        Assertions.assertEquals(0, allowed.getAllowedCombinations().size());
        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, Map.of("project", "alpha", "size", "Small")),
            "Provided parameter values are not allowed");
        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, null),
            "No parameters provided, but proxy spec expects parameters");
    }

    @Test
    public void testAutoSelectSingleChoice() throws InvalidParametersException {
        ProxySpec spec = proxySpecProvider.getSpec("values-expression");
        Authentication auth = authWithGroups("PROJECT_ALPHA");

        for (Map<String, String> provided : Arrays.asList(null, Map.<String, String>of())) {
            Optional<Pair<ParameterNames, ParameterValues>> res = parametersService.parseAndValidateRequest(auth, spec, provided);
            Assertions.assertTrue(res.isPresent());
            Assertions.assertEquals(Map.of("project", "alpha", "size", "s"), res.get().getSecond().getBackendValues());
        }
    }

    @Test
    public void testAutoSelectSeveralChoices() {
        ProxySpec spec = proxySpecProvider.getSpec("values-expression");
        Authentication auth = authWithGroups("PROJECT_ALPHA", "PROJECT_BETA");

        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, null),
            "No parameters provided, but proxy spec expects parameters");
    }

    @Test
    public void testAutoSelectDisabled() {
        ProxySpec spec = proxySpecProvider.getSpec("auto-select-disabled");
        Authentication auth = authWithGroups("PROJECT_ALPHA");

        Assertions.assertEquals(1, parametersService.calculateAllowedParametersForUser(auth, spec, null).getAllowedCombinations().size());
        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, null),
            "No parameters provided, but proxy spec expects parameters");
    }

    @Test
    public void testWithAccessControl() throws InvalidParametersException {
        when(authBackend.hasAuthorization()).thenReturn(true);

        ProxySpec spec = proxySpecProvider.getSpec("with-access-control");

        Authentication auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("thomas");

        AllowedParametersForUser allowedParametersForUser = parametersService.calculateAllowedParametersForUser(auth, spec, null);

        Assertions.assertEquals(10, allowedParametersForUser.getAllowedCombinations().size());
        Assertions.assertEquals(
            Arrays.asList(
                "base_r",
                "biogrid_r"
            ),
            allowedParametersForUser.getValues().get("environment"));
        Assertions.assertEquals(
            Arrays.asList(
                "3.0.6",
                "4.0.5",
                "4.1.3",
                "4.0.3"
            ),
            allowedParametersForUser.getValues().get("version"));
        Assertions.assertEquals(
            Arrays.asList(
                "2G",
                "4G",
                "8G"
            ),
            allowedParametersForUser.getValues().get("memory"));

        Assertions.assertTrue(allowedParametersForUser.getAllowedCombinations().contains(Arrays.asList(1, 1, 1)));
        Assertions.assertFalse(allowedParametersForUser.getAllowedCombinations().contains(Arrays.asList(1, 1, 4)));

        // try to "start" the app with correct parameters
        Map<String, String> providedParameters = Map.of(
            "environment", "base_r",
            "version", "4.0.5",
            "memory", "8G"
        );

        Assertions.assertTrue(parametersService.parseAndValidateRequest(auth, spec, providedParameters).isPresent());

        // try to "start" the app with not-allowed parameters
        Map<String, String> providedParameters2 = Map.of(
            "environment", "breeding_r",
            "version", "4.0.3",
            "memory", "5G"
        );

        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, providedParameters2),
            "Provided parameter values are not allowed");

        // try to "start" the app with not-allowed parameters
        Map<String, String> providedParameters3 = Map.of(
            "environment", "biogrid_r",
            "version", "4.0.3",
            "memory", "25G"
        );

        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, providedParameters3),
            "Provided parameter values are not allowed");
    }

    @Test
    public void testWithAccessControlWithGroupMembership() throws InvalidParametersException {
        when(authBackend.hasAuthorization()).thenReturn(true);

        ProxySpec spec = proxySpecProvider.getSpec("with-access-control");

        Authentication auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("thomas");
        when(userService.isMember(auth, "breeding")).thenReturn(true);

        AllowedParametersForUser allowedParametersForUser = parametersService.calculateAllowedParametersForUser(auth, spec, null);

        Assertions.assertEquals(11, allowedParametersForUser.getAllowedCombinations().size());
        Assertions.assertEquals(
            Arrays.asList(
                "base_r",
                "breeding_r",
                "biogrid_r"
            ),
            allowedParametersForUser.getValues().get("environment"));
        Assertions.assertEquals(
            Arrays.asList(
                "3.0.6",
                "4.0.5",
                "4.1.3",
                "4.0.3"
            ),
            allowedParametersForUser.getValues().get("version"));
        Assertions.assertEquals(
            Arrays.asList(
                "2G",
                "4G",
                "8G",
                "5G"
            ),
            allowedParametersForUser.getValues().get("memory"));

        Assertions.assertTrue(allowedParametersForUser.getAllowedCombinations().contains(Arrays.asList(1, 1, 1)));
        Assertions.assertFalse(allowedParametersForUser.getAllowedCombinations().contains(Arrays.asList(4, 1, 1)));

        // try to "start" the app with correct parameters
        Map<String, String> providedParameters = Map.of(
            "environment", "breeding_r",
            "version", "4.0.3",
            "memory", "5G"
        );

        Assertions.assertTrue(parametersService.parseAndValidateRequest(auth, spec, providedParameters).isPresent());

        // try to "start" the app with not-allowed parameters
        Map<String, String> providedParameters3 = Map.of(
            "environment", "biogrid_r",
            "version", "4.0.3",
            "memory", "25G"
        );

        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, providedParameters3),
            "Provided parameter values are not allowed");
    }

    @Test
    public void testWithAccessControlWithAccessExpression() throws InvalidParametersException {
        when(authBackend.hasAuthorization()).thenReturn(true);

        ProxySpec spec = proxySpecProvider.getSpec("with-access-control");

        Authentication auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("thomas");
        when(auth.getAuthorities()).thenReturn((Collection) Collections.singletonList(new SimpleGrantedAuthority("ROLE_DEV")));

        AllowedParametersForUser allowedParametersForUser = parametersService.calculateAllowedParametersForUser(auth, spec, null);

        Assertions.assertEquals(11, allowedParametersForUser.getAllowedCombinations().size());
        Assertions.assertEquals(
            Arrays.asList(
                "base_r",
                "biogrid_r"
            ),
            allowedParametersForUser.getValues().get("environment"));
        Assertions.assertEquals(
            Arrays.asList(
                "3.0.6",
                "4.0.5",
                "4.1.3",
                "4.1.13",
                "4.0.3"
            ),
            allowedParametersForUser.getValues().get("version"));
        Assertions.assertEquals(
            Arrays.asList(
                "2G",
                "4G",
                "8G"
            ),
            allowedParametersForUser.getValues().get("memory"));

        Assertions.assertTrue(allowedParametersForUser.getAllowedCombinations().contains(Arrays.asList(1, 1, 1)));
        Assertions.assertFalse(allowedParametersForUser.getAllowedCombinations().contains(Arrays.asList(4, 1, 1)));

        // try to "start" the app with correct parameters
        Map<String, String> providedParameters = Map.of(
            "environment", "biogrid_r",
            "version", "4.1.13",
            "memory", "8G"
        );

        Assertions.assertTrue(parametersService.parseAndValidateRequest(auth, spec, providedParameters).isPresent());

        // try to "start" the app with not-allowed parameters
        Map<String, String> providedParameters2 = Map.of(
            "environment", "breeding_r",
            "version", "4.0.3",
            "memory", "5G"
        );

        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, providedParameters2),
            "Provided parameter values are not allowed");

        // try to "start" the app with not-allowed parameters
        Map<String, String> providedParameters3 = Map.of(
            "environment", "biogrid_r",
            "version", "4.0.3",
            "memory", "25G"
        );

        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, providedParameters3),
            "Provided parameter values are not allowed");
    }

    @Test
    public void testWithAccessControlWithAccessUsers() throws InvalidParametersException {
        when(authBackend.hasAuthorization()).thenReturn(true);

        ProxySpec spec = proxySpecProvider.getSpec("with-access-control");

        Authentication auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("jeff");

        AllowedParametersForUser allowedParametersForUser = parametersService.calculateAllowedParametersForUser(auth, spec, null);

        Assertions.assertEquals(11, allowedParametersForUser.getAllowedCombinations().size());
        Assertions.assertEquals(
            Arrays.asList(
                "base_r",
                "biogrid_r"
            ),
            allowedParametersForUser.getValues().get("environment"));
        Assertions.assertEquals(
            Arrays.asList(
                "3.0.6",
                "4.0.5",
                "4.1.3",
                "4.0.3"
            ),
            allowedParametersForUser.getValues().get("version"));
        Assertions.assertEquals(
            Arrays.asList(
                "2G",
                "4G",
                "8G",
                "25G"
            ),
            allowedParametersForUser.getValues().get("memory"));

        Assertions.assertTrue(allowedParametersForUser.getAllowedCombinations().contains(Arrays.asList(1, 1, 1)));
        Assertions.assertTrue(allowedParametersForUser.getAllowedCombinations().contains(Arrays.asList(2, 4, 4)));
        Assertions.assertFalse(allowedParametersForUser.getAllowedCombinations().contains(Arrays.asList(1, 1, 4)));

        // try to "start" the app with correct parameters
        Map<String, String> providedParameters = Map.of(
            "environment", "biogrid_r",
            "version", "4.0.3",
            "memory", "25G"
        );

        Assertions.assertTrue(parametersService.parseAndValidateRequest(auth, spec, providedParameters).isPresent());

        // try to "start" the app with not-allowed parameters
        Map<String, String> providedParameters2 = Map.of(
            "environment", "breeding_r",
            "version", "4.0.3",
            "memory", "5G"
        );

        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, providedParameters2),
            "Provided parameter values are not allowed");

        // try to "start" the app with not-allowed parameters
        Map<String, String> providedParameters3 = Map.of(
            "environment", "biogrid_r",
            "version", "4.1.13",
            "memory", "8G"
        );

        Assertions.assertThrows(InvalidParametersException.class,
            () -> parametersService.parseAndValidateRequest(auth, spec, providedParameters3),
            "Provided parameter values are not allowed");
    }

}
