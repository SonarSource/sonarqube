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
package org.sonar.server.common.almsettings.gitlab;

import java.util.Optional;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Answers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sonar.alm.client.gitlab.GitlabApplicationClient;
import org.sonar.alm.client.gitlab.GitlabServerException;
import org.sonar.alm.client.gitlab.Project;
import org.sonar.db.DbClient;
import org.sonar.db.alm.pat.AlmPatDto;
import org.sonar.db.alm.setting.ALM;
import org.sonar.db.alm.setting.AlmSettingDto;
import org.sonar.server.common.almsettings.DevOpsProjectCreationContext;
import org.sonar.server.common.almsettings.DevOpsProjectDescriptor;
import org.sonar.server.user.UserSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GitlabDevOpsProjectCreationContextServiceTest {

  private static final long GITLAB_PROJECT_ID = 123L;
  private static final long FETCHED_PROJECT_ID = 456L;

  private static final DevOpsProjectDescriptor DEV_OPS_PROJECT_DESCRIPTOR = new DevOpsProjectDescriptor(ALM.GITHUB, "project-key", String.valueOf(GITLAB_PROJECT_ID), null);
  private static final String GITLAB_COM = "https://gitlab.com";
  private static final String DEFAULT_BRANCH_NAME = "default-branch";

  @Mock(answer = Answers.RETURNS_DEEP_STUBS)
  private DbClient dbClient;
  @Mock
  private UserSession userSession;
  @Mock
  private GitlabApplicationClient gitlabApplicationClient;
  @Mock
  private AlmSettingDto almSettingDto;

  @InjectMocks
  private GitlabDevOpsProjectCreationContextService gitlabDevOpsProjectService;

  @BeforeEach
  void setUp() {
    when(almSettingDto.getUrl()).thenReturn(GITLAB_COM);
    lenient().when(almSettingDto.getKey()).thenReturn("almKey");
  }

  @Test
  void create_whenGitlabProjectIdIsInvalid_throws() {
    DevOpsProjectDescriptor devOpsProjectDescriptor = mock();
    when(devOpsProjectDescriptor.repositoryIdentifier()).thenReturn("invalid");

    assertThatIllegalArgumentException()
      .isThrownBy(() -> gitlabDevOpsProjectService.create(almSettingDto, devOpsProjectDescriptor))
      .withMessage("GitLab project identifier must be a number, was 'invalid'");
  }

  @Test
  void createDevOpsProject_whenUserUuidIsNull_shouldThrow() {
    assertThatNullPointerException()
      .isThrownBy(() -> gitlabDevOpsProjectService.create(almSettingDto, DEV_OPS_PROJECT_DESCRIPTOR))
      .withMessage("User UUID cannot be null.");
  }

  @Test
  void createDevOpsProject_whenNoPat_shouldThrow() {
    when(userSession.getUuid()).thenReturn("user-uuid");
    when(dbClient.almPatDao().selectByUserAndAlmSetting(dbClient.openSession(false), userSession.getUuid(), almSettingDto)).thenReturn(Optional.empty());

    assertThatIllegalArgumentException()
      .isThrownBy(() -> gitlabDevOpsProjectService.create(almSettingDto, DEV_OPS_PROJECT_DESCRIPTOR))
      .withMessage("Personal access token for 'almKey' is missing");
  }

  @Test
  void create_whenGitlabClientFailsWithoutHttpStatus_propagatesError() {
    AlmPatDto almPatDto = mockPatExistence();

    when(gitlabApplicationClient.getProject(GITLAB_COM, almPatDto.getPersonalAccessToken(), GITLAB_PROJECT_ID)).thenThrow(new IllegalStateException("error"));

    assertThatIllegalStateException()
      .isThrownBy(() -> gitlabDevOpsProjectService.create(almSettingDto, DEV_OPS_PROJECT_DESCRIPTOR))
      .withMessage("error");
  }

  @Test
  void create_whenGitlabReturnsNotFound_throwsTokenOrProjectIdError() {
    AlmPatDto almPatDto = mockPatExistence();
    when(gitlabApplicationClient.getProject(GITLAB_COM, almPatDto.getPersonalAccessToken(), GITLAB_PROJECT_ID))
      .thenThrow(new GitlabServerException(404, "not found"));

    assertThatIllegalArgumentException()
      .isThrownBy(() -> gitlabDevOpsProjectService.create(almSettingDto, DEV_OPS_PROJECT_DESCRIPTOR))
      .withMessage("GitLab project with ID '123' was not found at 'https://gitlab.com', or your personal access token cannot access it. Check the project ID or replace your token.");
  }

  private static Stream<Arguments> tokenRejections() {
    return Stream.of(
      Arguments.of(401, "Invalid personal access token", "Invalid personal access token."),
      Arguments.of(403, "Your GitLab token has insufficient scope", "Your GitLab token has insufficient scope."),
      Arguments.of(403, "Forbidden access to GitLab. Verify your token's permissions and IP restrictions.",
        "Forbidden access to GitLab. Verify your token's permissions and IP restrictions."));
  }

  @ParameterizedTest
  @MethodSource("tokenRejections")
  void create_whenGitlabRejectsToken_throwsTokenError(int httpStatus, String gitlabMessage, String expectedReason) {
    AlmPatDto almPatDto = mockPatExistence();
    when(gitlabApplicationClient.getProject(GITLAB_COM, almPatDto.getPersonalAccessToken(), GITLAB_PROJECT_ID))
      .thenThrow(new GitlabServerException(httpStatus, gitlabMessage));

    assertThatIllegalArgumentException()
      .isThrownBy(() -> gitlabDevOpsProjectService.create(almSettingDto, DEV_OPS_PROJECT_DESCRIPTOR))
      .withMessage("Cannot access GitLab project with ID '123': " + expectedReason + " Check or replace your personal access token.");
  }

  @Test
  void create_whenGitlabFailsWithOtherError_throwsFetchError() {
    AlmPatDto almPatDto = mockPatExistence();
    when(gitlabApplicationClient.getProject(GITLAB_COM, almPatDto.getPersonalAccessToken(), GITLAB_PROJECT_ID))
      .thenThrow(new GitlabServerException(500, "server error"));

    assertThatIllegalStateException()
      .isThrownBy(() -> gitlabDevOpsProjectService.create(almSettingDto, DEV_OPS_PROJECT_DESCRIPTOR))
      .withMessage("Failed to fetch GitLab project with ID '123' from 'https://gitlab.com'");
  }

  private static Stream<Arguments> visibilitiesAndExpectedResults() {
    return Stream.of(
      Arguments.of("public", true),
      Arguments.of("private", false),
      Arguments.of("internal", false),
      Arguments.of("other", false)
    );
  }

  @ParameterizedTest
  @MethodSource("visibilitiesAndExpectedResults")
  void create_whenProjectFoundOnGitLab_createCorrectDevOpsProject(String gitlabVisibility, boolean isPublic) {
    AlmPatDto almPatDto = mockPatExistence();

    Project project = mockGitlabProject(gitlabVisibility, almPatDto, DEFAULT_BRANCH_NAME);

    DevOpsProjectCreationContext devOpsProjectCreationContext = gitlabDevOpsProjectService.create(almSettingDto, DEV_OPS_PROJECT_DESCRIPTOR);
    assertThat(devOpsProjectCreationContext.name()).isEqualTo(project.getName());
    assertThat(devOpsProjectCreationContext.fullName()).isEqualTo(project.getPathWithNamespace());
    assertThat(devOpsProjectCreationContext.devOpsPlatformIdentifier()).isEqualTo(String.valueOf(GITLAB_PROJECT_ID));
    assertThat(devOpsProjectCreationContext.url()).isEqualTo(project.getWebUrl());
    assertThat(devOpsProjectCreationContext.repoId()).isEqualTo(String.valueOf(FETCHED_PROJECT_ID));
    assertThat(devOpsProjectCreationContext.isPublic()).isEqualTo(isPublic);
    assertThat(devOpsProjectCreationContext.defaultBranchName()).isEqualTo(DEFAULT_BRANCH_NAME);
  }

  @Test
  void create_whenGitlabProjectHasNoDefaultBranch_leavesDefaultBranchNameNull() {
    AlmPatDto almPatDto = mockPatExistence();
    mockGitlabProject("private", almPatDto, null);

    DevOpsProjectCreationContext devOpsProjectCreationContext = gitlabDevOpsProjectService.create(almSettingDto, DEV_OPS_PROJECT_DESCRIPTOR);

    assertThat(devOpsProjectCreationContext.defaultBranchName()).isNull();
  }

  private AlmPatDto mockPatExistence() {
    when(userSession.getUuid()).thenReturn("user-uuid");

    AlmPatDto almPatDto = mock(AlmPatDto.class);
    when(almPatDto.getPersonalAccessToken()).thenReturn("token");
    when(dbClient.almPatDao().selectByUserAndAlmSetting(dbClient.openSession(false), userSession.getUuid(), almSettingDto)).thenReturn(Optional.of(almPatDto));
    return almPatDto;
  }

  private Project mockGitlabProject(String gitlabVisibility, AlmPatDto almPatDto, @Nullable String defaultBranchName) {
    Project project = mock(Project.class);
    when(project.getId()).thenReturn(FETCHED_PROJECT_ID);
    when(project.getName()).thenReturn("project-name");
    when(project.getPathWithNamespace()).thenReturn("project-path");
    when(project.getVisibility()).thenReturn(gitlabVisibility);
    when(project.getDefaultBranch()).thenReturn(defaultBranchName);
    when(gitlabApplicationClient.getProject(GITLAB_COM, almPatDto.getPersonalAccessToken(), GITLAB_PROJECT_ID)).thenReturn(project);
    return project;
  }

}
