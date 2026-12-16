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
package org.sonar.server.common.measure;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.sonar.db.DbTester;
import org.sonar.db.component.BranchType;
import org.sonar.db.component.ComponentDto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonar.api.measures.CoreMetrics.NCLOC_KEY;
import static org.sonar.api.measures.CoreMetrics.NCLOC_LANGUAGE_DISTRIBUTION_KEY;

class NclocByLanguageCalculatorIT {

  @RegisterExtension
  private final DbTester db = DbTester.create();

  private final NclocByLanguageCalculator underTest = new NclocByLanguageCalculator(db.getDbClient(),
    new ProjectLocDistributionDataProvider(db.getDbClient()));

  @BeforeEach
  void insertMetrics() {
    db.measures().insertMetric(m -> m.setKey(NCLOC_KEY));
    db.measures().insertMetric(m -> m.setKey(NCLOC_LANGUAGE_DISTRIBUTION_KEY));
  }

  @Test
  void compute_shouldSumTheLargestBranchOfEachPublicAndPrivateProject() {
    ComponentDto privateMainBranch = db.components().insertPrivateProject().getMainBranchComponent();
    insertNcloc(privateMainBranch, 100, "java=70;js=30");
    ComponentDto publicMainBranch = db.components().insertPublicProject().getMainBranchComponent();
    insertNcloc(publicMainBranch, 50, "java=40;abl=10");

    assertThat(underTest.compute()).containsOnly(Map.entry("java", 110L), Map.entry("js", 30L), Map.entry("abl", 10L));
  }

  @Test
  void compute_shouldCountTheLargestBranch_whenItIsNotTheMainBranch() {
    ComponentDto mainBranch = db.components().insertPrivateProject().getMainBranchComponent();
    insertNcloc(mainBranch, 100, "java=100");
    ComponentDto largerBranch = db.components().insertProjectBranch(mainBranch, b -> b.setKey("feature"));
    insertNcloc(largerBranch, 300, "java=200;abl=100");

    assertThat(underTest.compute()).containsOnly(Map.entry("java", 200L), Map.entry("abl", 100L));
  }

  @Test
  void compute_shouldCountAPullRequest_whenItIsTheLargestBranch() {
    ComponentDto mainBranch = db.components().insertPrivateProject().getMainBranchComponent();
    insertNcloc(mainBranch, 100, "java=100");
    ComponentDto pullRequest = db.components().insertProjectBranch(mainBranch, b -> b.setKey("42").setBranchType(BranchType.PULL_REQUEST));
    insertNcloc(pullRequest, 150, "java=150");

    assertThat(underTest.compute()).containsOnly(Map.entry("java", 150L));
  }

  @Test
  void compute_shouldIgnoreProjects_withoutNclocDistribution() {
    db.components().insertPrivateProject();
    ComponentDto mainBranch = db.components().insertPrivateProject().getMainBranchComponent();
    insertNcloc(mainBranch, 10, "abl=10");

    assertThat(underTest.compute()).containsOnly(Map.entry("abl", 10L));
  }

  @Test
  void compute_shouldBeEmpty_withoutProjects() {
    assertThat(underTest.compute()).isEmpty();
  }

  private void insertNcloc(ComponentDto branch, double ncloc, String distribution) {
    db.measures().insertMeasure(branch, m -> m.addValue(NCLOC_KEY, ncloc).addValue(NCLOC_LANGUAGE_DISTRIBUTION_KEY, distribution));
  }
}
