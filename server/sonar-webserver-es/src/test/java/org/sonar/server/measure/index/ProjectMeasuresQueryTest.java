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

import java.util.List;
import org.junit.Test;
import org.sonar.api.measures.Metric.Level;
import org.sonar.server.measure.index.ProjectMeasuresQuery.MetricCriterion;
import org.sonar.server.measure.index.ProjectMeasuresQuery.ValueRange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.sonar.api.measures.Metric.Level.OK;
import static org.sonar.server.measure.index.ProjectMeasuresQuery.Operator.EQ;
import static org.sonar.server.measure.index.ProjectMeasuresQuery.Operator.IN;

public class ProjectMeasuresQueryTest {

  private ProjectMeasuresQuery underTest = new ProjectMeasuresQuery();

  @Test
  public void empty_query() {
    assertThat(underTest.getMetricCriteria()).isEmpty();
    assertThat(underTest.getQualityGateStatus()).isEmpty();
  }

  @Test
  public void add_metric_criterion() {
    underTest.addMetricCriterion(MetricCriterion.create("coverage", EQ, 10d));

    assertThat(underTest.getMetricCriteria())
      .extracting(MetricCriterion::getMetricKey, MetricCriterion::getOperator, MetricCriterion::getValue)
      .containsOnly(tuple("coverage", EQ, 10d));
  }

  @Test
  public void isNoData_returns_true_when_no_data() {
    underTest.addMetricCriterion(MetricCriterion.createNoData("coverage"));

    assertThat(underTest.getMetricCriteria())
      .extracting(MetricCriterion::getMetricKey, MetricCriterion::isNoData)
      .containsOnly(tuple("coverage", true));
  }

  @Test
  public void isNoData_returns_false_when_data_exists() {
    underTest.addMetricCriterion(MetricCriterion.create("coverage", EQ, 10d));

    assertThat(underTest.getMetricCriteria())
      .extracting(MetricCriterion::getMetricKey, MetricCriterion::getOperator, MetricCriterion::isNoData)
      .containsOnly(tuple("coverage", EQ, false));
  }

  @Test
  public void set_quality_gate_status() {
    underTest.setQualityGateStatus(OK);

    assertThat(underTest.getQualityGateStatus()).contains(Level.OK);
  }

  @Test
  public void default_sort_is_by_name() {
    assertThat(underTest.getSort()).isEqualTo("name");
  }

  @Test
  public void fail_to_set_null_sort() {
    assertThatThrownBy(() -> underTest.setSort(null))
      .isInstanceOf(NullPointerException.class)
      .hasMessageContaining("Sort cannot be null");
  }

  @Test
  public void fail_to_get_value_when_no_data() {
    assertThatThrownBy(() -> MetricCriterion.createNoData("coverage").getValue())
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("The criterion for metric coverage has no data");
  }

  @Test
  public void fail_to_get_operator_when_no_data() {
    assertThatThrownBy(() -> MetricCriterion.createNoData("coverage").getOperator())
      .isInstanceOf(IllegalStateException.class)
      .hasMessageContaining("The criterion for metric coverage has no data");
  }

  @Test
  public void add_metric_criterion_with_in() {
    underTest.addMetricCriterion(MetricCriterion.createIn("reliability_rating", List.of(1d, 3d)));

    assertThat(underTest.getMetricCriteria())
      .extracting(MetricCriterion::getMetricKey, MetricCriterion::getOperator, MetricCriterion::getValues, MetricCriterion::isNoData)
      .containsOnly(tuple("reliability_rating", IN, List.of(1d, 3d), false));
  }

  @Test
  public void add_metric_criterion_with_in_ranges_and_no_data() {
    underTest.addMetricCriterion(MetricCriterion.createIn("coverage", List.of(), List.of(new ValueRange(null, 30d)), true));

    assertThat(underTest.getMetricCriteria())
      .extracting(MetricCriterion::getValues, MetricCriterion::getRanges, MetricCriterion::isIncludeNoData, MetricCriterion::isNoData)
      .containsOnly(tuple(List.of(), List.of(new ValueRange(null, 30d)), true, false));
  }

  @Test
  public void fail_to_create_range_without_bounds() {
    assertThatThrownBy(() -> new ValueRange(null, null))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessage("A range needs at least one bound");
  }

  @Test
  public void fail_to_create_empty_range() {
    assertThatThrownBy(() -> new ValueRange(30d, 30d))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessage("Range lower bound 30.0 must be lower than upper bound 30.0");
  }

  @Test
  public void fail_to_create_in_criterion_without_values() {
    List<Double> noValues = List.of();
    assertThatThrownBy(() -> MetricCriterion.createIn("reliability_rating", noValues))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessage("Values cannot be empty for metric reliability_rating");
  }

  @Test
  public void fail_to_create_single_value_criterion_with_in() {
    assertThatThrownBy(() -> MetricCriterion.create("reliability_rating", IN, 1d))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessage("Use createIn() for the IN operator");
  }

  @Test
  public void fail_to_get_value_on_in_criterion() {
    MetricCriterion criterion = MetricCriterion.createIn("reliability_rating", List.of(1d, 3d));

    assertThatThrownBy(criterion::getValue)
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("The criterion for metric reliability_rating has multiple values");
  }

  @Test
  public void fail_to_get_values_on_single_value_criterion() {
    MetricCriterion criterion = MetricCriterion.create("reliability_rating", EQ, 1d);

    assertThatThrownBy(criterion::getValues)
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("The criterion for metric reliability_rating has a single value");
  }
}
