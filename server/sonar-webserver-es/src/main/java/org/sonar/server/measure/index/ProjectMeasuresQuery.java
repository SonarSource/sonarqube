/*
 * SonarQube
 * Copyright (C) SonarSource Sàrl
 * mailto:info AT sonarsource DOT com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
 */
package org.sonar.server.measure.index;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import javax.annotation.Nullable;
import org.sonar.api.measures.Metric;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static java.lang.String.format;
import static java.util.Arrays.stream;
import static java.util.Objects.requireNonNull;

public class ProjectMeasuresQuery {

  public static final String SORT_BY_NAME = "name";
  public static final String SORT_BY_LAST_ANALYSIS_DATE = "analysisDate";
  public static final String SORT_BY_CREATION_DATE = "creationDate";

  private final List<MetricCriterion> metricCriteria = new ArrayList<>();
  private Metric.Level qualityGateStatus = null;
  private Set<String> projectUuids = null;
  private Set<String> languages = null;
  private Set<String> tags = null;
  private Set<String> qualifiers = null;
  private String sort = SORT_BY_NAME;
  private boolean asc = true;

  private String queryText = null;
  private boolean ignoreAuthorization = false;
  private boolean ignoreWarning = false;

  public ProjectMeasuresQuery addMetricCriterion(MetricCriterion metricCriterion) {
    this.metricCriteria.add(metricCriterion);
    return this;
  }

  public List<MetricCriterion> getMetricCriteria() {
    return metricCriteria;
  }

  public ProjectMeasuresQuery setQualityGateStatus(Metric.Level qualityGateStatus) {
    this.qualityGateStatus = requireNonNull(qualityGateStatus);
    return this;
  }

  public Optional<Metric.Level> getQualityGateStatus() {
    return Optional.ofNullable(qualityGateStatus);
  }

  public ProjectMeasuresQuery setProjectUuids(@Nullable Set<String> projectUuids) {
    this.projectUuids = projectUuids;
    return this;
  }

  public Optional<Set<String>> getProjectUuids() {
    return Optional.ofNullable(projectUuids);
  }

  public ProjectMeasuresQuery setLanguages(@Nullable Set<String> languages) {
    this.languages = languages;
    return this;
  }

  public Optional<Set<String>> getLanguages() {
    return Optional.ofNullable(languages);
  }

  public ProjectMeasuresQuery setTags(@Nullable Set<String> tags) {
    this.tags = tags;
    return this;
  }

  public Optional<Set<String>> getTags() {
    return Optional.ofNullable(tags);
  }

  public Optional<String> getQueryText() {
    return Optional.ofNullable(queryText);
  }

  public ProjectMeasuresQuery setQueryText(@Nullable String queryText) {
    this.queryText = queryText;
    return this;
  }

  public String getSort() {
    return sort;
  }

  public ProjectMeasuresQuery setSort(String sort) {
    this.sort = requireNonNull(sort, "Sort cannot be null");
    return this;
  }

  public boolean isAsc() {
    return asc;
  }

  public ProjectMeasuresQuery setAsc(boolean asc) {
    this.asc = asc;
    return this;
  }

  public boolean isIgnoreAuthorization() {
    return ignoreAuthorization;
  }

  public ProjectMeasuresQuery setIgnoreAuthorization(boolean ignoreAuthorization) {
    this.ignoreAuthorization = ignoreAuthorization;
    return this;
  }

  public boolean isIgnoreWarning() {
    return ignoreWarning;
  }

  public ProjectMeasuresQuery setIgnoreWarning(boolean ignoreWarning) {
    this.ignoreWarning = ignoreWarning;
    return this;
  }

  public Optional<Set<String>> getQualifiers() {
    return Optional.ofNullable(qualifiers);
  }

  public ProjectMeasuresQuery setQualifiers(@Nullable Set<String> qualifiers) {
    this.qualifiers = qualifiers;
    return this;
  }

  public static class MetricCriterion {
    private final String metricKey;
    @Nullable
    private final Operator operator;
    @Nullable
    private final Double value;
    private final List<Double> values;
    private final List<ValueRange> ranges;
    private final boolean includeNoData;

    private MetricCriterion(String metricKey, @Nullable Operator operator, @Nullable Double value, List<Double> values, List<ValueRange> ranges,
      boolean includeNoData) {
      this.metricKey = metricKey;
      this.operator = operator;
      this.value = value;
      this.values = values;
      this.ranges = ranges;
      this.includeNoData = includeNoData;
    }

    public String getMetricKey() {
      return metricKey;
    }

    public Operator getOperator() {
      checkDataAvailable();
      return operator;
    }

    public double getValue() {
      checkDataAvailable();
      checkState(operator != Operator.IN, "The criterion for metric %s has multiple values", metricKey);
      return value;
    }

    public List<Double> getValues() {
      checkInOperator();
      return values;
    }

    public List<ValueRange> getRanges() {
      checkInOperator();
      return ranges;
    }

    public boolean isIncludeNoData() {
      checkInOperator();
      return includeNoData;
    }

    public boolean isNoData() {
      return operator == null;
    }

    public static MetricCriterion createNoData(String metricKey) {
      return new MetricCriterion(requireNonNull(metricKey), null, null, List.of(), List.of(), false);
    }

    public static MetricCriterion create(String metricKey, Operator operator, double value) {
      checkArgument(requireNonNull(operator) != Operator.IN, "Use createIn() for the IN operator");
      return new MetricCriterion(requireNonNull(metricKey), operator, value, List.of(), List.of(), false);
    }

    public static MetricCriterion createIn(String metricKey, List<Double> values) {
      return createIn(metricKey, values, List.of(), false);
    }

    public static MetricCriterion createIn(String metricKey, List<Double> values, List<ValueRange> ranges, boolean includeNoData) {
      checkArgument(!requireNonNull(values).isEmpty() || !requireNonNull(ranges).isEmpty() || includeNoData,
        "Values cannot be empty for metric %s", metricKey);
      return new MetricCriterion(requireNonNull(metricKey), Operator.IN, null, List.copyOf(values), List.copyOf(ranges), includeNoData);
    }

    private void checkDataAvailable() {
      checkState(!isNoData(), "The criterion for metric %s has no data", metricKey);
    }

    private void checkInOperator() {
      checkDataAvailable();
      checkState(operator == Operator.IN, "The criterion for metric %s has a single value", metricKey);
    }
  }

  /**
   * Same bounds as the range facets: {@code from} is inclusive, {@code to} is exclusive, a null bound is open.
   */
  public record ValueRange(@Nullable Double from, @Nullable Double to) {
    public ValueRange {
      checkArgument(from != null || to != null, "A range needs at least one bound");
      checkArgument(from == null || to == null || from < to, "Range lower bound %s must be lower than upper bound %s", from, to);
    }
  }

  public enum Operator {
    LT("<"), LTE("<="), GT(">"), GTE(">="), EQ("="), IN("in");

    String value;

    Operator(String value) {
      this.value = value;
    }

    public String getValue() {
      return value;
    }

    public static Operator getByValue(String value) {
      return stream(Operator.values())
        .filter(operator -> operator.getValue().equalsIgnoreCase(value))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException(format("Unknown operator '%s'", value)));
    }
  }

}
