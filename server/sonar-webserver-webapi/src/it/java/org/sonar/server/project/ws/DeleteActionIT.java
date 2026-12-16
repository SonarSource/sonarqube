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
package org.sonar.server.project.ws;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.Rule;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.sonar.api.utils.System2;
import org.sonar.db.permission.ProjectPermission;
import org.sonar.db.DbClient;
import org.sonar.db.DbSession;
import org.sonar.db.DbTester;
import org.sonar.db.component.BranchDto;
import org.sonar.db.component.ComponentDto;
import org.sonar.db.component.ProjectData;
import org.sonar.db.permission.GlobalPermission;
import org.sonar.db.project.ProjectDto;
import org.sonar.db.user.UserDto;
import org.sonar.db.webhook.WebhookDbTester;
import org.sonar.db.webhook.WebhookDto;
import org.sonar.server.component.ComponentCleanerService;
import org.sonar.server.es.TestIndexers;
import org.sonar.server.exceptions.NotFoundException;
import org.sonar.server.exceptions.UnauthorizedException;
import org.sonar.server.project.DeletedProject;
import org.sonar.server.project.Project;
import org.sonar.server.project.ProjectLifeCycleListener;
import org.sonar.server.project.ProjectLifeCycleListeners;
import org.sonar.server.project.ProjectLifeCycleListenersImpl;
import org.sonarsource.organizations.api.event.ProjectDeletedEvent;
import org.sonarsource.sonarqube.events.api.Event;
import org.sonarsource.sonarqube.events.api.EventAsyncClient;
import org.sonarsource.sonarqube.events.api.EventSource;
import org.sonarsource.sonarqube.events.api.EventSourceBuilder;
import org.sonar.server.tester.UserSessionRule;
import org.sonar.server.ws.TestRequest;
import org.sonar.server.ws.TestResponse;
import org.sonar.server.ws.WsActionTester;
import org.sonarsource.history.model.EntityType;
import org.sonarsource.history.model.IssueTtrHistory;
import org.sonarsource.history.model.MeasureHistoryRow;
import org.sonarsource.history.server.db.HistoryMyBatisConfExtension;
import org.sonarsource.history.server.db.mapper.IssueTtrHistoryMapperFragments;
import org.sonarsource.history.server.db.repository.IssueTtrHistoryRepository;
import org.sonarsource.history.server.db.repository.MeasureHistoryRepository;

import static java.util.Collections.singleton;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.sonar.db.user.UserTesting.newUserDto;
import static org.sonar.server.component.TestComponentFinder.from;
import static org.sonarqube.ws.client.project.ProjectsWsParameters.PARAM_PROJECT;

public class DeleteActionIT {
  private final System2 system2 = System2.INSTANCE;

  @Rule
  public final DbTester db = DbTester.createWithConfExtensions(system2, List.of(new HistoryMyBatisConfExtension(IssueTtrHistoryMapperFragments.class)));
  @Rule
  public final UserSessionRule userSessionRule = UserSessionRule.standalone();

  private final DbClient dbClient = db.getDbClient();
  private final DbSession dbSession = db.getSession();
  private final WebhookDbTester webhookDbTester = db.webhooks();
  private final ComponentCleanerService componentCleanerService = mock(ComponentCleanerService.class);
  private final ProjectLifeCycleListeners projectLifeCycleListeners = mock(ProjectLifeCycleListeners.class);
  private final MeasureHistoryRepository measureHistoryRepository = new MeasureHistoryRepository();
  private final IssueTtrHistoryRepository issueTtrHistoryRepository = new IssueTtrHistoryRepository();

  private final DeleteAction underTest = new DeleteAction(
    componentCleanerService,
    from(db),
    dbClient,
    userSessionRule, projectLifeCycleListeners);
  private final WsActionTester tester = new WsActionTester(underTest);

  @Test
  public void global_administrator_deletes_project_by_key() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto rootComponent = projectData.getMainBranchComponent();
    userSessionRule.logIn().addPermission(GlobalPermission.ADMINISTER);

    call(tester.newRequest().setParam(PARAM_PROJECT, rootComponent.getKey()));

    assertThat(verifyDeletedKey()).isEqualTo(rootComponent.getKey());
    Project from = Project.from(projectData.getProjectDto());
    String mainBranchUuid = projectData.getMainBranchDto().getUuid();
    verify(projectLifeCycleListeners).onProjectsDeleted(singleton(new DeletedProject(from, mainBranchUuid)));
  }

  @Test
  public void deleting_a_project_publishes_one_project_deleted_event() {
    ProjectData projectData = db.components().insertPrivateProject();
    userSessionRule.logIn().addPermission(GlobalPermission.ADMINISTER);
    EventAsyncClient eventAsyncClient = mock(EventAsyncClient.class);
    when(eventAsyncClient.publishCrossDomainEvents(any())).thenReturn(CompletableFuture.completedFuture(null));
    EventSourceBuilder eventSourceBuilder = mock(EventSourceBuilder.class);
    when(eventSourceBuilder.build(any(), any())).thenReturn(new EventSource("domain", "service", null, null, null));
    ProjectLifeCycleListeners listeners = new ProjectLifeCycleListenersImpl(
      new ProjectLifeCycleListener[] {new ProjectDeletedEventPublisher(eventAsyncClient, eventSourceBuilder, system2)});
    WsActionTester ws = new WsActionTester(new DeleteAction(componentCleanerService, from(db), dbClient, userSessionRule, listeners));

    call(ws.newRequest().setParam(PARAM_PROJECT, projectData.getProjectDto().getKey()));

    ArgumentCaptor<Collection<Event<?>>> events = ArgumentCaptor.forClass(Collection.class);
    verify(eventAsyncClient).publishCrossDomainEvents(events.capture());
    assertThat(events.getValue()).singleElement().satisfies(event -> {
      assertThat(event.metadata().eventType()).isEqualTo(ProjectDeletedEvent.EVENT_TYPE);
      assertThat(event.payload()).isInstanceOfSatisfying(ProjectDeletedEvent.class,
        payload -> assertThat(payload.projectUuid()).isEqualTo(projectData.getProjectDto().getUuid()));
    });
  }

  @Test
  public void project_administrator_deletes_the_project_by_key() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    userSessionRule.logIn().addProjectPermission(ProjectPermission.ADMIN, projectData.getProjectDto());

    call(tester.newRequest().setParam(PARAM_PROJECT, project.getKey()));

    assertThat(verifyDeletedKey()).isEqualTo(project.getKey());
    verify(projectLifeCycleListeners).onProjectsDeleted(singleton(new DeletedProject(Project.from(projectData.getProjectDto()),projectData.getMainBranchDto().getUuid())));
  }

  @Test
  public void project_deletion_should_delete_history() {
    ProjectData projectData = db.components().insertPrivateProject();
    BranchDto branch = db.components().insertProjectBranch(projectData.getProjectDto());
    insertHistory(projectData.getMainBranchDto());
    insertHistory(branch);

    assertThat(db.countRowsOfTable(dbSession, "issue_count_latest")).isEqualTo(2);
    db.commit();
    userSessionRule.logIn().addProjectPermission(ProjectPermission.ADMIN, projectData.getProjectDto());
    DeleteAction underTestLocal = new DeleteAction(
      new ComponentCleanerService(dbClient, new TestIndexers()),
      from(db), dbClient, userSessionRule, projectLifeCycleListeners);

    new WsActionTester(underTestLocal)
      .newRequest()
      .setParam(PARAM_PROJECT, projectData.projectKey())
      .execute();

    assertThat(db.countRowsOfTable(dbSession, "issue_count_history")).isZero();

    assertThat(db.countRowsOfTable(dbSession, "issue_count_latest")).isZero();
    assertThat(db.countRowsOfTable(dbSession, "measure_history")).isZero();
    assertThat(db.countRowsOfTable(dbSession, "issue_ttr_history")).isZero();
  }

  @Test
  public void project_deletion_also_ensure_that_homepage_on_this_project_if_it_exists_is_cleared() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    UserDto insert = dbClient.userDao().insert(dbSession,
      newUserDto().setHomepageType("PROJECT").setHomepageParameter(projectData.projectUuid()));
    dbSession.commit();
    userSessionRule.logIn().addProjectPermission(ProjectPermission.ADMIN, projectData.getProjectDto());
    DeleteAction underTestLocal = new DeleteAction(
      new ComponentCleanerService(dbClient, new TestIndexers()),
      from(db), dbClient, userSessionRule, projectLifeCycleListeners);

    new WsActionTester(underTestLocal)
      .newRequest()
      .setParam(PARAM_PROJECT, project.getKey())
      .execute();

    UserDto userReloaded = dbClient.userDao().selectByUuid(dbSession, insert.getUuid());
    assertThat(userReloaded.getHomepageType()).isNull();
    assertThat(userReloaded.getHomepageParameter()).isNull();
  }

  @Test
  public void project_deletion_also_ensure_that_webhooks_on_this_project_if_they_exists_are_deleted() {
    ProjectDto project = db.components().insertPrivateProject().getProjectDto();
    webhookDbTester.insertWebhook(project);
    webhookDbTester.insertWebhook(project);
    webhookDbTester.insertWebhook(project);
    webhookDbTester.insertWebhook(project);

    userSessionRule.logIn().addProjectPermission(ProjectPermission.ADMIN, project);
    DeleteAction underTestLocal = new DeleteAction(
      new ComponentCleanerService(dbClient, new TestIndexers()),
      from(db), dbClient, userSessionRule, projectLifeCycleListeners);

    new WsActionTester(underTestLocal)
      .newRequest()
      .setParam(PARAM_PROJECT, project.getKey())
      .execute();

    List<WebhookDto> webhookDtos = dbClient.webhookDao().selectByProject(dbSession, project);
    assertThat(webhookDtos).isEmpty();
  }

  @Test
  public void return_404_if_not_project_admin_nor_global_admin() {
    ProjectData project = db.components().insertPrivateProject();

    userSessionRule.logIn()
      .addProjectPermission(ProjectPermission.CODEVIEWER, project.getProjectDto())
      .addProjectPermission(ProjectPermission.ISSUE_ADMIN, project.getProjectDto())
      .addProjectPermission(ProjectPermission.USER, project.getProjectDto());

    TestRequest request = tester.newRequest().setParam(PARAM_PROJECT, project.projectKey());
    assertThatThrownBy(() -> call(request))
      .isInstanceOf(NotFoundException.class)
      .hasMessage("Project '%s' not found", project.projectKey());
    verifyNoInteractions(componentCleanerService, projectLifeCycleListeners);
  }

  @Test
  public void return_404_if_no_project_permissions() {
    ProjectData project = db.components().insertPrivateProject();
    userSessionRule.logIn();

    TestRequest request = tester.newRequest().setParam(PARAM_PROJECT, project.projectKey());
    assertThatThrownBy(() -> call(request))
      .isInstanceOf(NotFoundException.class)
      .hasMessage("Project '%s' not found", project.projectKey());
    verifyNoInteractions(componentCleanerService, projectLifeCycleListeners);
  }

  @Test
  public void return_404_if_project_does_not_exist() {
    userSessionRule.logIn();

    TestRequest request = tester.newRequest().setParam(PARAM_PROJECT, "missing-project");
    assertThatThrownBy(() -> call(request))
      .isInstanceOf(NotFoundException.class)
      .hasMessage("Project 'missing-project' not found");
    verifyNoInteractions(componentCleanerService, projectLifeCycleListeners);
  }

  @Test
  public void return_404_if_project_does_not_exist_for_global_admin() {
    userSessionRule.logIn().addPermission(GlobalPermission.ADMINISTER);

    TestRequest request = tester.newRequest().setParam(PARAM_PROJECT, "missing-project");
    assertThatThrownBy(() -> call(request))
      .isInstanceOf(NotFoundException.class)
      .hasMessage("Project 'missing-project' not found");
    verifyNoInteractions(componentCleanerService, projectLifeCycleListeners);
  }

  @Test
  public void return_401_if_not_logged_in() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();

    userSessionRule.anonymous();

    TestRequest request = tester.newRequest().setParam(PARAM_PROJECT, project.getKey());
    assertThatThrownBy(() -> call(request))
      .isInstanceOf(UnauthorizedException.class);
  }

  private String verifyDeletedKey() {
    ArgumentCaptor<ProjectDto> argument = ArgumentCaptor.forClass(ProjectDto.class);
    verify(componentCleanerService).deleteEntity(any(DbSession.class), argument.capture());
    return argument.getValue().getKey();
  }

  private void call(TestRequest request) {
    TestResponse result = request.execute();
    result.assertNoContent();
  }

  private void insertHistory(BranchDto branch) {
    Instant recordedAt = Instant.now();
    db.executeInsert("issue_count_history",
      "entity_id", branch.getUuid(),
      "entity_type", "PROJECT_BRANCH",
      "dimension_id", 1,
      "recorded_at_epoch", recordedAt.toEpochMilli(),
      "issue_count", 1);
    db.executeInsert("issue_count_latest",
      "entity_id", branch.getUuid(),
      "entity_type", "PROJECT_BRANCH",
      "dimension_id", 1,
      "recorded_at_epoch", recordedAt.toEpochMilli(),
      "issue_count", 1);
    measureHistoryRepository.upsert(dbSession, new MeasureHistoryRow(1, branch.getUuid(), EntityType.PROJECT_BRANCH, recordedAt, "1"));
    issueTtrHistoryRepository.upsert(dbSession, new IssueTtrHistory(branch.getUuid(), EntityType.PROJECT_BRANCH, 1, recordedAt, 1L, 1));
  }
}
