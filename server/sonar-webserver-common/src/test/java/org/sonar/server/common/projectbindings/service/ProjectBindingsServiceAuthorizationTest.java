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
package org.sonar.server.common.projectbindings.service;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.sonar.db.DbTester;
import org.sonar.db.alm.setting.AlmSettingDto;
import org.sonar.db.permission.GlobalPermission;
import org.sonar.db.permission.ProjectPermission;
import org.sonar.db.project.ProjectDto;
import org.sonar.db.user.GroupDto;
import org.sonar.db.user.UserDto;
import org.sonar.server.common.SearchResults;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration regression test, against a real database, for the per-project authorization
 * invariant enforced by {@link ProjectBindingsService#findProjectBindingsByRequest(ProjectBindingsSearchRequest, String)}.
 * <p>
 * It locks down the security property that a user must never be able to discover project bindings
 * (and therefore project keys and source-code repository information) of projects they are not authorized
 * to browse (no {@code USER} permission, direct or via group membership, and the project is not public),
 * even when that user holds the unrelated global {@code PROVISION_PROJECTS} permission.
 */
class ProjectBindingsServiceAuthorizationTest {

  @RegisterExtension
  private final DbTester db = DbTester.create();

  private final ProjectBindingsService underTest = new ProjectBindingsService(db.getDbClient());

  @Test
  void findProjectBindingsByRequestReturnsOnlyAuthorizedAndPublicBindingsWhenUserHasOnlyGlobalProvisionPermission() {
    UserDto user = db.users().insertUser();
    db.users().insertGlobalPermissionOnUser(user, GlobalPermission.PROVISION_PROJECTS);

    AlmSettingDto almSetting = db.almSettings().insertGitHubAlmSetting();

    // private project, no permission granted to the user at all: must NOT be visible
    ProjectDto noPermissionProject = db.components().insertPrivateProject().getProjectDto();
    db.almSettings().insertGitHubProjectAlmSetting(almSetting, noPermissionProject, dto -> dto.setAlmRepo("shared-repo"));

    // private project, but the user has direct USER permission on it: must be visible
    ProjectDto authorizedPrivateProject = db.components().insertPrivateProject().getProjectDto();
    db.users().insertProjectPermissionOnUser(user, ProjectPermission.USER, authorizedPrivateProject);
    db.almSettings().insertGitHubProjectAlmSetting(almSetting, authorizedPrivateProject, dto -> dto.setAlmRepo("shared-repo"));

    // public project: must be visible regardless of explicit permission
    ProjectDto publicProject = db.components().insertPublicProject().getProjectDto();
    db.almSettings().insertGitHubProjectAlmSetting(almSetting, publicProject, dto -> dto.setAlmRepo("shared-repo"));

    ProjectBindingsSearchRequest request = new ProjectBindingsSearchRequest("shared-repo", null, null, 1, 100);

    SearchResults<ProjectBindingInformation> results = underTest.findProjectBindingsByRequest(request, user.getUuid());

    assertThat(results.total()).isEqualTo(2);
    assertThat(results.searchResults())
      .extracting(ProjectBindingInformation::projectKey)
      .containsExactlyInAnyOrder(authorizedPrivateProject.getKey(), publicProject.getKey())
      .doesNotContain(noPermissionProject.getKey());
  }

  @Test
  void findProjectBindingsByRequestReturnsBindingWhenUserPermissionGrantedViaGroup() {
    UserDto user = db.users().insertUser();
    GroupDto group = db.users().insertGroup();
    db.users().insertMember(group, user);

    AlmSettingDto almSetting = db.almSettings().insertGitHubAlmSetting();

    ProjectDto groupAuthorizedProject = db.components().insertPrivateProject().getProjectDto();
    db.users().insertEntityPermissionOnGroup(group, ProjectPermission.USER, groupAuthorizedProject);
    db.almSettings().insertGitHubProjectAlmSetting(almSetting, groupAuthorizedProject, dto -> dto.setAlmRepo("group-repo"));

    ProjectDto noPermissionProject = db.components().insertPrivateProject().getProjectDto();
    db.almSettings().insertGitHubProjectAlmSetting(almSetting, noPermissionProject, dto -> dto.setAlmRepo("group-repo"));

    ProjectBindingsSearchRequest request = new ProjectBindingsSearchRequest("group-repo", null, null, 1, 100);

    SearchResults<ProjectBindingInformation> results = underTest.findProjectBindingsByRequest(request, user.getUuid());

    assertThat(results.total()).isEqualTo(1);
    assertThat(results.searchResults())
      .extracting(ProjectBindingInformation::projectKey)
      .containsExactly(groupAuthorizedProject.getKey());
  }

  @Test
  void findProjectBindingsByRequestAppliesAuthorizationBeforePaging() {
    UserDto user = db.users().insertUser();
    AlmSettingDto almSetting = db.almSettings().insertGitHubAlmSetting();

    List<String> authorizedProjectKeys = IntStream.range(0, 5)
      .mapToObj(i -> {
        ProjectDto project = db.components().insertPrivateProject().getProjectDto();
        db.users().insertProjectPermissionOnUser(user, ProjectPermission.USER, project);
        db.almSettings().insertGitHubProjectAlmSetting(almSetting, project, dto -> dto.setAlmRepo("paged-repo"));
        return project.getKey();
      })
      .toList();

    List<String> unauthorizedProjectKeys = IntStream.range(0, 5)
      .mapToObj(i -> {
        ProjectDto project = db.components().insertPrivateProject().getProjectDto();
        db.almSettings().insertGitHubProjectAlmSetting(almSetting, project, dto -> dto.setAlmRepo("paged-repo"));
        return project.getKey();
      })
      .toList();

    ProjectBindingsSearchRequest firstPageRequest = new ProjectBindingsSearchRequest("paged-repo", null, null, 1, 3);
    ProjectBindingsSearchRequest secondPageRequest = new ProjectBindingsSearchRequest("paged-repo", null, null, 2, 3);

    SearchResults<ProjectBindingInformation> firstPage = underTest.findProjectBindingsByRequest(firstPageRequest, user.getUuid());
    SearchResults<ProjectBindingInformation> secondPage = underTest.findProjectBindingsByRequest(secondPageRequest, user.getUuid());

    assertThat(firstPage.searchResults()).hasSize(3);
    assertThat(firstPage.total()).isEqualTo(5);
    assertThat(secondPage.searchResults()).hasSize(2);
    assertThat(secondPage.total()).isEqualTo(5);

    List<String> allReturnedProjectKeys = Stream.concat(
        firstPage.searchResults().stream().map(ProjectBindingInformation::projectKey),
        secondPage.searchResults().stream().map(ProjectBindingInformation::projectKey))
      .toList();

    assertThat(allReturnedProjectKeys)
      .containsExactlyInAnyOrderElementsOf(authorizedProjectKeys)
      .doesNotContainAnyElementsOf(unauthorizedProjectKeys);
  }

  @Test
  void findProjectBindingsByRequestWithPageSizeZeroCountsOnlyAuthorizedBindings() {
    UserDto user = db.users().insertUser();
    AlmSettingDto almSetting = db.almSettings().insertGitHubAlmSetting();

    ProjectDto authorizedProject = db.components().insertPrivateProject().getProjectDto();
    db.users().insertProjectPermissionOnUser(user, ProjectPermission.USER, authorizedProject);
    db.almSettings().insertGitHubProjectAlmSetting(almSetting, authorizedProject, dto -> dto.setAlmRepo("zero-page-repo"));

    ProjectDto unauthorizedProject = db.components().insertPrivateProject().getProjectDto();
    db.almSettings().insertGitHubProjectAlmSetting(almSetting, unauthorizedProject, dto -> dto.setAlmRepo("zero-page-repo"));

    ProjectBindingsSearchRequest request = new ProjectBindingsSearchRequest("zero-page-repo", null, null, 1, 0);

    SearchResults<ProjectBindingInformation> results = underTest.findProjectBindingsByRequest(request, user.getUuid());

    assertThat(results.searchResults()).isEmpty();
    assertThat(results.total()).isEqualTo(1);
  }

  @Test
  void findProjectBindingsByRequestWithRepositoryUrlReturnsOnlyAuthorizedBinding() {
    UserDto user = db.users().insertUser();
    AlmSettingDto almSetting = db.almSettings().insertGitHubAlmSetting();

    // GitHub strategy queries on alm_repo using the "org/repo" slug built from the parsed URL.
    ProjectDto authorizedProject = db.components().insertPrivateProject().getProjectDto();
    db.users().insertProjectPermissionOnUser(user, ProjectPermission.USER, authorizedProject);
    db.almSettings().insertGitHubProjectAlmSetting(almSetting, authorizedProject, dto -> dto.setAlmRepo("org/repo"));

    ProjectDto unauthorizedProject = db.components().insertPrivateProject().getProjectDto();
    db.almSettings().insertGitHubProjectAlmSetting(almSetting, unauthorizedProject, dto -> dto.setAlmRepo("org/repo"));

    ProjectBindingsSearchRequest request = new ProjectBindingsSearchRequest(null, null, "https://github.com/org/repo", 1, 100);

    SearchResults<ProjectBindingInformation> results = underTest.findProjectBindingsByRequest(request, user.getUuid());

    assertThat(results.total()).isEqualTo(1);
    assertThat(results.searchResults())
      .extracting(ProjectBindingInformation::projectKey)
      .containsExactly(authorizedProject.getKey());
  }

}
