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

import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.sonar.db.DbClient;
import org.sonar.db.DbSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NclocByLanguageCalculatorTest {

  private final DbClient dbClient = mock(DbClient.class, Mockito.RETURNS_DEEP_STUBS);
  private final ProjectLocDistributionDataProvider projectLocDistributionDataProvider = mock(ProjectLocDistributionDataProvider.class);
  private final DbSession dbSession = mock(DbSession.class);

  @Test
  void compute_shouldSumTheDistributionsPerLanguage() {
    when(dbClient.openSession(false)).thenReturn(dbSession);
    when(projectLocDistributionDataProvider.getProjectLocDistribution(dbSession)).thenReturn(List.of(
      new ProjectLocDistributionDto("project1", "branch1-p1", "java=5000;xml=1000;js=1000"),
      new ProjectLocDistributionDto("project2", "branch1-p2", "java=10000;csharp=2000"),
      new ProjectLocDistributionDto("project3", "branch1-p3", "java=7000;js=500")));

    assertThat(new NclocByLanguageCalculator(dbClient, projectLocDistributionDataProvider).compute())
      .containsOnlyKeys("java", "xml", "csharp", "js")
      .containsEntry("java", 22000L)
      .containsEntry("xml", 1000L)
      .containsEntry("csharp", 2000L)
      .containsEntry("js", 1500L);
  }
}
