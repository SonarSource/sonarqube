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
package org.sonar.server.issue.ws;

import java.util.List;
import java.util.stream.IntStream;
import javax.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.sonar.api.impl.utils.TestSystem2;
import org.sonar.api.issue.IssueStatus;
import org.sonar.api.issue.impact.Severity;
import org.sonar.api.issue.impact.SoftwareQuality;
import org.sonar.api.rule.RuleKey;
import org.sonar.api.server.ws.Request;
import org.sonar.api.server.ws.Response;
import org.sonar.api.utils.System2;
import org.sonar.core.issue.IssueProducer;
import org.sonar.core.rule.RuleType;
import org.sonar.core.util.SequenceUuidFactory;
import org.sonar.db.DbClient;
import org.sonar.db.DbTester;
import org.sonar.db.component.BranchType;
import org.sonar.db.component.ComponentDto;
import org.sonar.db.component.ProjectData;
import org.sonar.db.issue.ImpactDto;
import org.sonar.db.issue.IssueDto;
import org.sonar.db.report.IssueStatsByRuleKeyDaoImpl;
import org.sonar.db.rule.RuleDto;
import org.sonar.server.es.EsTester;
import org.sonar.server.exceptions.ForbiddenException;
import org.sonar.server.exceptions.NotFoundException;
import org.sonar.server.exceptions.UnauthorizedException;
import org.sonar.server.issue.IssueFieldsSetter;
import org.sonar.server.issue.IssueFinder;
import org.sonar.server.issue.TaintChecker;
import org.sonar.server.issue.TestIssueChangePostProcessor;
import org.sonar.server.issue.TransitionService;
import org.sonar.server.issue.WebIssueStorage;
import org.sonar.server.issue.index.IssueIndexer;
import org.sonar.server.issue.index.IssueIteratorFactory;
import org.sonar.server.issue.notification.IssuesChangesNotificationSerializer;
import org.sonar.server.issue.workflow.IssueWorkflow;
import org.sonar.server.issue.workflow.codequalityissue.CodeQualityIssueWorkflow;
import org.sonar.server.issue.workflow.codequalityissue.CodeQualityIssueWorkflowActionsFactory;
import org.sonar.server.issue.workflow.codequalityissue.CodeQualityIssueWorkflowDefinition;
import org.sonar.server.issue.workflow.securityhotspot.SecurityHotspotWorkflow;
import org.sonar.server.issue.workflow.securityhotspot.SecurityHotspotWorkflowActionsFactory;
import org.sonar.server.issue.workflow.securityhotspot.SecurityHotspotWorkflowDefinition;
import org.sonar.server.notification.NotificationManager;
import org.sonar.server.pushapi.issues.IssueChangeEventService;
import org.sonar.server.rule.DefaultRuleFinder;
import org.sonar.server.rule.RuleDescriptionFormatter;
import org.sonar.server.tester.UserSessionRule;
import org.sonar.server.ws.TestRequest;
import org.sonar.server.ws.TestResponse;
import org.sonar.server.ws.WsAction;
import org.sonar.server.ws.WsActionTester;
import org.sonarsource.compliancereports.dao.AggregationType;
import org.sonarsource.compliancereports.dao.IssueStats;
import org.sonarsource.compliancereports.ingestion.IssueIngestionService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.sonar.api.issue.Issue.RESOLUTION_FIXED;
import static org.sonar.api.issue.Issue.STATUS_CONFIRMED;
import static org.sonar.api.issue.Issue.STATUS_IN_SANDBOX;
import static org.sonar.api.issue.Issue.STATUS_OPEN;
import static org.sonar.api.rule.Severity.MAJOR;
import static org.sonar.core.rule.RuleType.CODE_SMELL;
import static org.sonar.db.component.ComponentTesting.newFileDto;
import static org.sonar.db.issue.IssueTesting.newIssue;
import static org.sonar.db.permission.ProjectPermission.CODEVIEWER;
import static org.sonar.db.permission.ProjectPermission.ISSUE_ADMIN;
import static org.sonar.db.permission.ProjectPermission.USER;

@Tag("elasticsearch")
class DoTransitionActionIT {

  private static final long NOW = 999_776_888L;

  private System2 system2 = new TestSystem2().setNow(NOW);

  @RegisterExtension
  public DbTester db = DbTester.create(system2);

  @RegisterExtension
  public EsTester es = EsTester.create();

  @RegisterExtension
  public UserSessionRule userSession = UserSessionRule.standalone();

  private DbClient dbClient = db.getDbClient();

  private IssueChangeEventService issueChangeEventService = mock(IssueChangeEventService.class);
  private IssueFieldsSetter updater = new IssueFieldsSetter();
  private IssueWorkflow workflow = new IssueWorkflow(
    new CodeQualityIssueWorkflow(new CodeQualityIssueWorkflowActionsFactory(updater), new CodeQualityIssueWorkflowDefinition(), mock(TaintChecker.class)),
    new SecurityHotspotWorkflow(new SecurityHotspotWorkflowActionsFactory(updater), new SecurityHotspotWorkflowDefinition()));
  private TransitionService transitionService = new TransitionService(userSession, workflow);
  private OperationResponseWriter responseWriter = mock(OperationResponseWriter.class);
  private IssueIndexer issueIndexer = new IssueIndexer(es.client(), dbClient, new IssueIteratorFactory(dbClient), null);
  private TestIssueChangePostProcessor issueChangePostProcessor = new TestIssueChangePostProcessor();
  private IssuesChangesNotificationSerializer issuesChangesSerializer = new IssuesChangesNotificationSerializer();
  private IssueUpdater issueUpdater = new IssueUpdater(dbClient,
    new WebIssueStorage(system2, dbClient, new DefaultRuleFinder(dbClient, mock(RuleDescriptionFormatter.class)), issueIndexer, new SequenceUuidFactory()),
    mock(NotificationManager.class), issueChangePostProcessor, issuesChangesSerializer);
  private ArgumentCaptor<SearchResponseData> preloadedSearchResponseDataCaptor = ArgumentCaptor.forClass(SearchResponseData.class);
  private IssueStatsByRuleKeyDaoImpl issueStatsByRuleKeyDaoImpl = new IssueStatsByRuleKeyDaoImpl(dbClient);
  private IssueEventsPublisher issueEventsPublisher = mock(IssueEventsPublisher.class);

  private WsAction underTest = new DoTransitionAction(dbClient, userSession, issueChangeEventService,
    new IssueFinder(dbClient, userSession), issueUpdater, transitionService, responseWriter, system2,
    new IssueStatsUpdater(new IssueIngestionService(issueStatsByRuleKeyDaoImpl)), issueEventsPublisher);
  private WsActionTester tester = new WsActionTester(underTest);

  @Test
  void do_transition() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto rule = db.rules().insertIssueRule();
    IssueDto issue = db.issues().insertIssue(rule, project, file, i -> i.setStatus(STATUS_OPEN).setResolution(null).setType(CODE_SMELL));
    userSession.logIn(db.users().insertUser()).addProjectPermission(USER, projectData.getProjectDto()).registerBranches(projectData.getMainBranchDto());

    call(issue.getKey(), "confirm");

    verify(responseWriter).write(eq(issue.getKey()), preloadedSearchResponseDataCaptor.capture(), any(Request.class), any(Response.class), eq(true));
    verifyContentOfPreloadedSearchResponseData(issue);
    verify(issueChangeEventService).distributeIssueChangeEvent(any(), any(), any(), any(), any(), any(), any());
    IssueDto issueReloaded = db.getDbClient().issueDao().selectByKey(db.getSession(), issue.getKey()).get();
    assertThat(issueReloaded.getStatus()).isEqualTo(STATUS_CONFIRMED);
    assertThat(issueChangePostProcessor.calledComponents()).containsExactlyInAnyOrder(file);
  }

  @Test
  void do_transition_publishes_status_updated_event_for_hunter_agent_issue() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto rule = db.rules().insertIssueRule();
    IssueDto issue = db.issues().insertIssue(rule, project, file,
      i -> i.setStatus(STATUS_OPEN).setResolution(null).setType(CODE_SMELL).setIssueProducer(IssueProducer.HUNTER_AGENT));
    userSession.logIn(db.users().insertUser()).addProjectPermission(USER, projectData.getProjectDto()).registerBranches(projectData.getMainBranchDto());

    call(issue.getKey(), "confirm");

    verify(issueEventsPublisher).publishStatusUpdated(issue.getKey(), IssueStatus.CONFIRMED);
  }

  @Test
  void do_transition_does_not_publish_status_updated_event_for_scanner_issue() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto rule = db.rules().insertIssueRule();
    IssueDto issue = db.issues().insertIssue(rule, project, file,
      i -> i.setStatus(STATUS_OPEN).setResolution(null).setType(CODE_SMELL).setIssueProducer(IssueProducer.SCANNER));
    userSession.logIn(db.users().insertUser()).addProjectPermission(USER, projectData.getProjectDto()).registerBranches(projectData.getMainBranchDto());

    call(issue.getKey(), "confirm");

    verifyNoInteractions(issueEventsPublisher);
  }

  @ParameterizedTest
  @CsvSource(textBlock = """
    5,OPEN,falsepositive,4
    5,OPEN,accept,4
    1,OPEN,accept,0
    5,OPEN,resolve,4
    1,OPEN,resolve,0
    5,RESOLVED,reopen,1
    1,RESOLVED,reopen,1
    """)
  void issue_transition_updates_issue_stats(int existingIssueCount, String status, String transition, int expectedIssueCount) {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleKey ruleKey = RuleKey.of("java", "S123");
    RuleDto rule = db.rules().insertIssueRule(ruleKey);
    List<IssueDto> issues = IntStream.range(0, existingIssueCount)
      .mapToObj(i -> db.issues().insertIssue(rule, project, file, issue -> issue.setStatus(status).setResolution(status.equals("RESOLVED") ? RESOLUTION_FIXED : null).setRuleKey(ruleKey.repository(), ruleKey.rule())
        .setType(CODE_SMELL)
        .setSeverity("MAJOR")
        .addImpact(new ImpactDto(SoftwareQuality.SECURITY, Severity.BLOCKER))))
      .toList();
    userSession.logIn(db.users().insertUser())
      .addProjectPermission(USER, projectData.getProjectDto())
      .addProjectPermission(ISSUE_ADMIN, projectData.getProjectDto())
      .registerBranches(projectData.getMainBranchDto());
    IssueStatsByRuleKeyDaoImpl issueStatsByRuleKeyDao = new IssueStatsByRuleKeyDaoImpl(dbClient);
    if (!issues.isEmpty() && !status.equals("RESOLVED")) {
      issueStatsByRuleKeyDao.deleteAndInsertIssueStats(project.uuid(), AggregationType.PROJECT, List.of(
        new IssueStats(issues.get(0).getRuleKey().toString(), existingIssueCount, 3, 5, 0, 0))
      );
    }

    call(issues.get(0).getKey(), transition);

    // verify issue stats updated
    var issueStats = issueStatsByRuleKeyDao.getIssueStats(project.uuid(), AggregationType.PROJECT);

    if (expectedIssueCount > 0) {
      assertThat(issueStats)
        .containsOnly(
          new IssueStats(issues.get(0).getRuleKey().toString(), expectedIssueCount, 3, 5, 0, 0)
        );
    } else {
      assertThat(issueStats).isEmpty();
    }
  }

  @ParameterizedTest
  @CsvSource(textBlock = """
    0,OPEN,confirm,CONFIRMED
    1,OPEN,confirm,CONFIRMED
    5,OPEN,confirm,CONFIRMED
    0,REOPENED,confirm,CONFIRMED
    1,REOPENED,confirm,CONFIRMED
    5,REOPENED,confirm,CONFIRMED
    0,CONFIRMED,unconfirm,REOPENED
    1,CONFIRMED,unconfirm,REOPENED
    5,CONFIRMED,unconfirm,REOPENED
    """)
  void confirm_and_unconfirm_leave_issue_stats_unchanged(int issueCount, String status, String transition, String expectedStatus) {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto rule = db.rules().insertIssueRule();
    IssueDto issue = db.issues().insertIssue(rule, project, file,
      i -> i.setStatus(status).setResolution(null).setType(CODE_SMELL));
    userSession.logIn(db.users().insertUser())
      .addProjectPermission(USER, projectData.getProjectDto())
      .registerBranches(projectData.getMainBranchDto());
    List<IssueStats> initialStats = issueCount == 0 ? List.of() : List.of(new IssueStats(rule.getKey().toString(), issueCount, 3, 5, 0, 0));
    issueStatsByRuleKeyDaoImpl.deleteAndInsertIssueStats(project.uuid(), AggregationType.PROJECT, initialStats);

    call(issue.getKey(), transition);

    assertThat(issueStatsByRuleKeyDaoImpl.getIssueStats(project.uuid(), AggregationType.PROJECT)).containsExactlyElementsOf(initialStats);
    IssueDto updatedIssue = dbClient.issueDao().selectByKey(db.getSession(), issue.getKey()).orElseThrow();
    assertThat(updatedIssue.getStatus()).isEqualTo(expectedStatus);
    assertThat(updatedIssue.getResolution()).isNull();
  }

  @ParameterizedTest
  @CsvSource(textBlock = """
    0,reopen,OPEN,,1
    2,reopen,OPEN,,3
    0,confirm,CONFIRMED,,1
    2,confirm,CONFIRMED,,3
    0,resolve,RESOLVED,FIXED,0
    2,resolve,RESOLVED,FIXED,2
    0,falsepositive,RESOLVED,FALSE-POSITIVE,0
    2,falsepositive,RESOLVED,FALSE-POSITIVE,2
    0,accept,RESOLVED,WONTFIX,0
    2,accept,RESOLVED,WONTFIX,2
    0,wontfix,RESOLVED,WONTFIX,0
    2,wontfix,RESOLVED,WONTFIX,2
    """)
  void sandbox_transitions_only_adjust_counts_when_issue_becomes_counted(int existingCount, String transition, String expectedStatus,
    @Nullable String expectedResolution, int expectedCount) {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto rule = db.rules().insertIssueRule();
    IssueDto sandboxIssue = db.issues().insertIssue(rule, project, file, issue -> issue
      .setStatus(STATUS_IN_SANDBOX).setResolution(null).setType(CODE_SMELL).setSeverity(MAJOR)
      .addImpact(new ImpactDto(SoftwareQuality.SECURITY, Severity.BLOCKER)));
    IntStream.range(0, existingCount).forEach(index -> db.issues().insertIssue(rule, project, file,
      issue -> issue.setStatus(STATUS_OPEN).setResolution(null).setType(CODE_SMELL).setSeverity(MAJOR)));
    userSession.logIn(db.users().insertUser())
      .addProjectPermission(USER, projectData.getProjectDto())
      .addProjectPermission(ISSUE_ADMIN, projectData.getProjectDto())
      .registerBranches(projectData.getMainBranchDto());
    List<IssueStats> initialStats = existingCount == 0 ? List.of()
      : List.of(new IssueStats(rule.getKey().toString(), existingCount, 3, 5, 0, 0));
    issueStatsByRuleKeyDaoImpl.deleteAndInsertIssueStats(project.uuid(), AggregationType.PROJECT, initialStats);

    call(sandboxIssue.getKey(), transition);

    List<IssueStats> expectedStats = expectedCount == 0 ? List.of()
      : List.of(new IssueStats(rule.getKey().toString(), expectedCount, 3, 5, 0, 0));
    assertThat(issueStatsByRuleKeyDaoImpl.getIssueStats(project.uuid(), AggregationType.PROJECT)).containsExactlyElementsOf(expectedStats);
    IssueDto updatedIssue = dbClient.issueDao().selectByKey(db.getSession(), sandboxIssue.getKey()).orElseThrow();
    assertThat(updatedIssue.getStatus()).isEqualTo(expectedStatus);
    assertThat(updatedIssue.getResolution()).isEqualTo(expectedResolution);
  }

  @Test
  void do_transition_is_not_distributed_for_pull_request() {
    RuleDto rule = db.rules().insertIssueRule();
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();

    ComponentDto pullRequest = db.components().insertProjectBranch(project, b -> b.setKey("myBranch1")
      .setBranchType(BranchType.PULL_REQUEST)
      .setMergeBranchUuid(project.uuid()));

    ComponentDto file = db.components().insertComponent(newFileDto(pullRequest));
    IssueDto issue = newIssue(rule, pullRequest, file).setType(CODE_SMELL).setSeverity(MAJOR);
    db.issues().insertIssue(issue);
    userSession.logIn(db.users().insertUser()).addProjectPermission(USER, projectData.getProjectDto()).addProjectBranchMapping(projectData.projectUuid(), pullRequest);

    call(issue.getKey(), "confirm");

    verifyNoInteractions(issueChangeEventService);
  }

  @Test
  void transition_succeeds_on_external_issue() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto externalRule = db.rules().insertIssueRule(r -> r.setIsExternal(true));
    IssueDto externalIssue = db.issues().insertIssue(externalRule, project, file, i -> i.setStatus(STATUS_OPEN).setResolution(null).setType(CODE_SMELL));
    userSession.logIn(db.users().insertUser()).addProjectPermission(USER, projectData.getProjectDto()).registerBranches(projectData.getMainBranchDto());

    call(externalIssue.getKey(), "confirm");
    IssueDto issueReloaded = db.getDbClient().issueDao().selectByKey(db.getSession(), externalIssue.getKey()).get();
    assertThat(issueReloaded.getStatus()).isEqualTo(STATUS_CONFIRMED);
  }

  @Test
  void fail_if_hotspot() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto rule = db.rules().insertHotspotRule();
    IssueDto hotspot = db.issues().insertHotspot(rule, project, file, i -> i.setType(RuleType.SECURITY_HOTSPOT));
    userSession.logIn().addProjectPermission(USER, projectData.getProjectDto()).registerBranches(projectData.getMainBranchDto());

    String hotspotKey = hotspot.getKey();
    assertThatThrownBy(() -> call(hotspotKey, "confirm"))
      .isInstanceOf(NotFoundException.class)
      .hasMessage("Issue with key '%s' does not exist", hotspotKey);
  }

  @Test
  void fail_if_issue_does_not_exist() {
    userSession.logIn();

    assertThatThrownBy(() -> call("UNKNOWN", "confirm"))
      .isInstanceOf(NotFoundException.class);
  }

  @Test
  void fail_if_no_issue_param() {
    userSession.logIn();

    assertThatThrownBy(() -> call(null, "confirm"))
      .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void fail_if_no_transition_param() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto rule = db.rules().insertIssueRule();
    IssueDto issue = db.issues().insertIssue(rule, project, file, i -> i.setStatus(STATUS_OPEN).setResolution(null).setType(CODE_SMELL));
    userSession.logIn().addProjectPermission(USER, projectData.getProjectDto()).registerBranches(projectData.getMainBranchDto());

    assertThatThrownBy(() -> call(issue.getKey(), null))
      .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void fail_if_not_enough_permission_to_access_issue() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto rule = db.rules().insertIssueRule();
    IssueDto issue = db.issues().insertIssue(rule, project, file, i -> i.setStatus(STATUS_OPEN).setResolution(null).setType(CODE_SMELL));
    userSession.logIn().addProjectPermission(CODEVIEWER, projectData.getProjectDto()).registerBranches(projectData.getMainBranchDto());

    assertThatThrownBy(() -> call(issue.getKey(), "confirm"))
      .isInstanceOf(ForbiddenException.class);
  }

  @Test
  void fail_if_not_enough_permission_to_apply_transition() {
    ProjectData projectData = db.components().insertPrivateProject();
    ComponentDto project = projectData.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));
    RuleDto rule = db.rules().insertIssueRule();
    IssueDto issue = db.issues().insertIssue(rule, project, file, i -> i.setStatus(STATUS_OPEN).setResolution(null).setType(CODE_SMELL));
    userSession.logIn().addProjectPermission(USER, projectData.getProjectDto()).registerBranches(projectData.getMainBranchDto());

    // False-positive transition is requiring issue admin permission
    assertThatThrownBy(() -> call(issue.getKey(), "falsepositive"))
      .isInstanceOf(ForbiddenException.class);
  }

  @Test
  void fail_if_not_authenticated() {
    assertThatThrownBy(() -> call("ISSUE_KEY", "confirm"))
      .isInstanceOf(UnauthorizedException.class);
  }

  private TestResponse call(@Nullable String issueKey, @Nullable String transition) {
    TestRequest request = tester.newRequest();
    if (issueKey != null) {
      request.setParam("issue", issueKey);
    }
    if (transition != null) {
      request.setParam("transition", transition);
    }
    return request.execute();
  }

  private void verifyContentOfPreloadedSearchResponseData(IssueDto issue) {
    SearchResponseData preloadedSearchResponseData = preloadedSearchResponseDataCaptor.getValue();
    assertThat(preloadedSearchResponseData.getIssues())
      .extracting(IssueDto::getKey)
      .containsOnly(issue.getKey());
    assertThat(preloadedSearchResponseData.getRules())
      .extracting(RuleDto::getKey)
      .containsOnly(issue.getRuleKey());
    assertThat(preloadedSearchResponseData.getComponents())
      .extracting(ComponentDto::uuid)
      .containsOnly(issue.getComponentUuid(), issue.getProjectUuid());
  }

}
