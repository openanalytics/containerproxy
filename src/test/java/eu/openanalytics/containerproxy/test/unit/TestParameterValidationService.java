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

import com.google.common.base.Throwables;
import eu.openanalytics.containerproxy.ContainerProxyApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.Resource;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class TestParameterValidationService {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner();

    private void test(String resource, String expectedError) {
        this.contextRunner
            .withInitializer(new TestPropertyLoader(resource))
            .withUserConfiguration(ContainerProxyApplication.class)
            .run(context -> {
                assertThat(context)
                    .hasFailed();
                assertThat(Throwables.getRootCause(context.getStartupFailure()).getMessage())
                    .contains(expectedError);

            });
    }

    @Test
    public void testParameterDefinitionErrors() {
        test("classpath:application-parameters-validation-1.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: id of parameter may not be null");
        test("classpath:application-parameters-validation-2.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: duplicate parameter id 'parameter1'");
        test("classpath:application-parameters-validation-3.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: displayName may not be blank of parameter with id 'parameter1'");
        test("classpath:application-parameters-validation-4.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: description may not be blank of parameter with id 'parameter1'");
        test("classpath:application-parameters-validation-8.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: parameter id 'parameter1$#>>>.;;' is invalid, id may only exists out of Latin letters, numbers," +
            " dash and underscore");
    }

    @Test
    public void testValueSetErrors() {
        test("classpath:application-parameters-validation-5.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: value set 1 is missing values for parameter with id 'parameter1'");
        test("classpath:application-parameters-validation-6.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: value set 0 contains some duplicate values for parameter parameter1");
        test("classpath:application-parameters-validation-7.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: value set 0 contains values for more parameters than there are defined");
        test("classpath:application-parameters-validation-11.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: value set 0 contains both values and values-expression for parameter parameter1");
        test("classpath:application-parameters-validation-12.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: value set 0 contains a blank values-expression for parameter parameter1");
    }

    @Test
    public void testDefaultValueErrors() {
        test("classpath:application-parameters-validation-9.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: not every parameter has a default value. Either define no defaults, or defaults for all " +
            "parameters");
        test("classpath:application-parameters-validation-10.yaml", "Configuration error: error in parameters of spec 'big-parameters', error: default value for parameter with id 'parameter2' is not defined in a value-set");
    }

    public static class TestPropertyLoader implements ApplicationContextInitializer<ConfigurableApplicationContext> {

        private final String location;

        public TestPropertyLoader(String resource) {
            this.location = resource;
        }

        @Override
        public void initialize(ConfigurableApplicationContext configurableApplicationContext) {
            try {
                MutablePropertySources propertySources = configurableApplicationContext.getEnvironment().getPropertySources();
                Resource resource = configurableApplicationContext.getResource(location);
                YamlPropertySourceLoader sourceLoader = new YamlPropertySourceLoader();
                List<PropertySource<?>> yamlTestProperties = sourceLoader.load("yamlTestProperties", resource);
                propertySources.addFirst(yamlTestProperties.getFirst());
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

    }
}
