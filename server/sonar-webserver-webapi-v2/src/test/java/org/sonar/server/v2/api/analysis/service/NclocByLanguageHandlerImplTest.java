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
package org.sonar.server.v2.api.analysis.service;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.sonar.db.DbClient;
import org.sonar.db.DbSession;
import org.sonar.db.permission.GlobalPermission;
import org.sonar.db.permission.ProjectPermission;
import org.sonar.db.project.ProjectDto;
import org.sonar.server.common.measure.InstanceNclocByLanguage;
import org.sonar.server.exceptions.ForbiddenException;
import org.sonar.server.user.UserSession;
import org.sonar.server.v2.api.analysis.response.NclocByLanguageRestResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NclocByLanguageHandlerImplTest {

  private static final String PROJECT_KEY = "my-project";
  private static final Instant COMPUTED_AT = Instant.parse("2027-01-05T10:00:00Z");

  private final DbClient dbClient = mock(DbClient.class, RETURNS_DEEP_STUBS);
  private final DbSession dbSession = mock();
  private final UserSession userSession = mock(UserSession.class);
  private final InstanceNclocByLanguage instanceNclocByLanguage = mock(InstanceNclocByLanguage.class);
  private final ProjectDto project = new ProjectDto().setKey(PROJECT_KEY).setUuid("project-uuid");

  private final NclocByLanguageHandlerImpl underTest = new NclocByLanguageHandlerImpl(dbClient, userSession, instanceNclocByLanguage);

  @BeforeEach
  void setUp() {
    when(dbClient.openSession(false)).thenReturn(dbSession);
    when(dbClient.projectDao().selectProjectByKey(dbSession, PROJECT_KEY)).thenReturn(Optional.of(project));
    when(instanceNclocByLanguage.get()).thenReturn(new InstanceNclocByLanguage.Snapshot(Map.of("java", 5000L, "abl", 1200L), COMPUTED_AT));
  }

  @Test
  void getNclocByLanguage_shouldReturnTheNclocOfEveryLanguage_sortedByLanguage() {
    when(userSession.hasEntityPermission(ProjectPermission.SCAN, project)).thenReturn(true);

    NclocByLanguageRestResponse response = underTest.getNclocByLanguage(PROJECT_KEY);

    assertThat(response.nclocByLanguage()).containsExactly(entry("abl", 1200L), entry("java", 5000L));
    assertThat(response.computedAt()).isEqualTo(COMPUTED_AT);
  }

  @Test
  void getNclocByLanguage_shouldBeAllowed_withTheGlobalScanPermission() {
    when(userSession.hasPermission(GlobalPermission.SCAN)).thenReturn(true);

    assertThat(underTest.getNclocByLanguage(PROJECT_KEY).nclocByLanguage()).containsOnlyKeys("abl", "java");
  }

  @Test
  void getNclocByLanguage_shouldBeAllowed_forANewProject_withThePermissionToProvisionProjects() {
    when(dbClient.projectDao().selectProjectByKey(dbSession, "new-project")).thenReturn(Optional.empty());
    when(userSession.hasPermission(GlobalPermission.PROVISION_PROJECTS)).thenReturn(true);

    assertThat(underTest.getNclocByLanguage("new-project").nclocByLanguage()).containsOnlyKeys("abl", "java");
  }

  @Test
  void getNclocByLanguage_shouldBeForbidden_withoutThePermissionToAnalyzeTheProject() {
    when(userSession.hasPermission(GlobalPermission.PROVISION_PROJECTS)).thenReturn(true);

    assertThatThrownBy(() -> underTest.getNclocByLanguage(PROJECT_KEY)).isInstanceOf(ForbiddenException.class);
    verifyNoInteractions(instanceNclocByLanguage);
  }

  @Test
  void getNclocByLanguage_shouldBeForbidden_forANewProject_withoutThePermissionToProvisionProjects() {
    when(dbClient.projectDao().selectProjectByKey(dbSession, "new-project")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> underTest.getNclocByLanguage("new-project")).isInstanceOf(ForbiddenException.class);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = " ")
  void getNclocByLanguage_shouldRequireTheAdministrationOfTheInstance_withoutProjectKey(String projectKey) {
    assertThat(underTest.getNclocByLanguage(projectKey).nclocByLanguage()).containsOnlyKeys("abl", "java");
    verify(userSession).checkIsSystemAdministrator();
    verify(dbClient, never()).openSession(anyBoolean());
  }

  @Test
  void getNclocByLanguage_shouldBeForbidden_withoutProjectKey_whenNotAdministrator() {
    doThrow(new ForbiddenException("Insufficient privileges")).when(userSession).checkIsSystemAdministrator();

    assertThatThrownBy(() -> underTest.getNclocByLanguage(null)).isInstanceOf(ForbiddenException.class);
    verifyNoInteractions(instanceNclocByLanguage);
  }
}
