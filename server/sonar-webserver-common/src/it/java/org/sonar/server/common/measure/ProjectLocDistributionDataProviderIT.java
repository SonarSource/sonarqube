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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.sonar.db.DbTester;
import org.sonar.db.component.BranchType;
import org.sonar.db.component.ComponentDto;
import org.sonar.db.component.ProjectData;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonar.api.measures.CoreMetrics.NCLOC_KEY;
import static org.sonar.api.measures.CoreMetrics.NCLOC_LANGUAGE_DISTRIBUTION_KEY;

class ProjectLocDistributionDataProviderIT {

  @RegisterExtension
  private final DbTester db = DbTester.create();

  private final ProjectLocDistributionDataProvider underTest = new ProjectLocDistributionDataProvider(db.getDbClient());

  @BeforeEach
  void insertMetrics() {
    db.measures().insertMetric(m -> m.setKey(NCLOC_KEY));
    db.measures().insertMetric(m -> m.setKey(NCLOC_LANGUAGE_DISTRIBUTION_KEY));
  }

  @Test
  void getProjectLocDistribution_shouldReturnTheLargestBranchOfEachProject() {
    ProjectData project1 = db.components().insertPrivateProject();
    insertNcloc(project1.getMainBranchComponent(), 100, "java=100");
    ComponentDto project1Branch = db.components().insertProjectBranch(project1.getMainBranchComponent(), b -> b.setKey("feature"));
    insertNcloc(project1Branch, 300, "java=200;js=100");
    ComponentDto project1PullRequest = db.components().insertProjectBranch(project1.getMainBranchComponent(),
      b -> b.setKey("1").setBranchType(BranchType.PULL_REQUEST));
    insertNcloc(project1PullRequest, 200, "java=200");

    ProjectData project2 = db.components().insertPublicProject();
    insertNcloc(project2.getMainBranchComponent(), 500, "abl=500");
    ComponentDto project2Branch = db.components().insertProjectBranch(project2.getMainBranchComponent(), b -> b.setKey("feature"));
    insertNcloc(project2Branch, 50, "abl=50");

    ProjectData project3 = db.components().insertPrivateProject();
    insertNcloc(project3.getMainBranchComponent(), 10, "js=10");
    ComponentDto project3PullRequest = db.components().insertProjectBranch(project3.getMainBranchComponent(),
      b -> b.setKey("2").setBranchType(BranchType.PULL_REQUEST));
    insertNcloc(project3PullRequest, 20, "js=20");

    assertThat(underTest.getProjectLocDistribution(db.getSession())).containsExactlyInAnyOrder(
      new ProjectLocDistributionDto(project1.projectUuid(), project1Branch.uuid(), "java=200;js=100"),
      new ProjectLocDistributionDto(project2.projectUuid(), project2.mainBranchUuid(), "abl=500"),
      new ProjectLocDistributionDto(project3.projectUuid(), project3PullRequest.uuid(), "js=20"));
  }

  @Test
  void getProjectLocDistribution_shouldIgnoreBranchesWithoutNcloc() {
    ProjectData project = db.components().insertPrivateProject();
    insertNcloc(project.getMainBranchComponent(), 100, "java=100");
    ComponentDto branchWithoutNcloc = db.components().insertProjectBranch(project.getMainBranchComponent(), b -> b.setKey("feature"));
    db.measures().insertMeasure(branchWithoutNcloc, m -> m.addValue(NCLOC_LANGUAGE_DISTRIBUTION_KEY, "java=1000"));

    assertThat(underTest.getProjectLocDistribution(db.getSession()))
      .containsExactly(new ProjectLocDistributionDto(project.projectUuid(), project.mainBranchUuid(), "java=100"));
  }

  @Test
  void getProjectLocDistribution_shouldIgnoreProjects_whoseLargestBranchHasNoDistribution() {
    ProjectData projectWithoutDistribution = db.components().insertPrivateProject();
    db.measures().insertMeasure(projectWithoutDistribution.getMainBranchComponent(), m -> m.addValue(NCLOC_KEY, 100d));
    db.components().insertPrivateProject();
    ProjectData project = db.components().insertPrivateProject();
    insertNcloc(project.getMainBranchComponent(), 10, "js=10");

    assertThat(underTest.getProjectLocDistribution(db.getSession()))
      .containsExactly(new ProjectLocDistributionDto(project.projectUuid(), project.mainBranchUuid(), "js=10"));
  }

  @Test
  void getProjectLocDistribution_shouldBeEmpty_withoutProjects() {
    assertThat(underTest.getProjectLocDistribution(db.getSession())).isEmpty();
  }

  private void insertNcloc(ComponentDto branch, double ncloc, String distribution) {
    db.measures().insertMeasure(branch, m -> m.addValue(NCLOC_KEY, ncloc).addValue(NCLOC_LANGUAGE_DISTRIBUTION_KEY, distribution));
  }
}
