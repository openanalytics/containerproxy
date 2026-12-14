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
package eu.openanalytics.containerproxy.model.spec;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class Parameters {

    private List<ParameterDefinition> definitions;
    private List<ValueSet> valueSets;
    private String template;
    private boolean autoSelectSingleChoice = false;

    public List<ParameterDefinition> getDefinitions() {
        return definitions;
    }

    public void setDefinitions(List<ParameterDefinition> definitions) {
        this.definitions = definitions;
    }

    public List<String> getIds() {
        return definitions.stream().map(ParameterDefinition::getId).toList();
    }

    public List<ValueSet> getValueSets() {
        return valueSets;
    }

    public void setValueSets(List<ValueSet> valueSets) {
        this.valueSets = valueSets;
    }

    public String getTemplate() {
        return template;
    }

    public void setTemplate(String template) {
        this.template = template;
    }

    public boolean isAutoSelectSingleChoice() {
        return autoSelectSingleChoice;
    }

    public void setAutoSelectSingleChoice(boolean autoSelectSingleChoice) {
        this.autoSelectSingleChoice = autoSelectSingleChoice;
    }

    public static class ValueSet {

        private AccessControl accessControl;
        private Map<String, List<String>> values = new HashMap<>();
        private Map<String, String> valuesExpression = new HashMap<>();

        private String name = null;

        public void setValues(Map<String, List<String>> values) {
            this.values = values;
        }

        public Map<String, String> getValuesExpression() {
            return valuesExpression;
        }

        public void setValuesExpression(Map<String, String> valuesExpression) {
            this.valuesExpression = valuesExpression;
        }

        public boolean hasValuesExpression() {
            return !valuesExpression.isEmpty();
        }

        public boolean hasValuesExpression(String parameterId) {
            return valuesExpression.containsKey(parameterId);
        }

        public boolean hasStaticValues(String parameterId) {
            return values.containsKey(parameterId) && !values.get(parameterId).isEmpty();
        }

        public AccessControl getAccessControl() {
            return accessControl;
        }

        public void setAccessControl(AccessControl accessControl) {
            this.accessControl = accessControl;
        }

        public boolean containsParameter(String parameterId) {
            return hasStaticValues(parameterId) || hasValuesExpression(parameterId);
        }

        /**
         * Returns the static values of the parameter, null when the values are given by an expression that is not yet resolved.
         */
        public List<String> getParameterValues(String parameterId) {
            return values.get(parameterId);
        }

        public Set<String> getParameterIds() {
            Set<String> ids = new LinkedHashSet<>(values.keySet());
            ids.addAll(valuesExpression.keySet());
            return ids;
        }

        /**
         * Creates a copy of this value set where the expressions are replaced by the given values.
         */
        public ValueSet withResolvedValues(Map<String, List<String>> resolvedValues) {
            ValueSet result = new ValueSet();
            result.accessControl = accessControl;
            result.name = name;
            result.values = new HashMap<>(values);
            result.values.putAll(resolvedValues);
            return result;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
