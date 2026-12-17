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
package org.sonar.ce.task.projectanalysis.step;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import javax.annotation.Nullable;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.ArgumentCaptor;
import org.sonar.api.notifications.Notification;
import org.sonar.api.rule.RuleKey;
import org.sonar.api.utils.Duration;
import org.sonar.api.utils.System2;
import org.sonar.ce.task.projectanalysis.analysis.AnalysisMetadataHolderRule;
import org.sonar.ce.task.projectanalysis.component.Component;
import org.sonar.ce.task.projectanalysis.component.DefaultBranchImpl;
import org.sonar.ce.task.projectanalysis.component.TreeRootHolderRule;
import org.sonar.ce.task.projectanalysis.issue.IssueCreationDateCalculator;
import org.sonar.ce.task.projectanalysis.issue.NewIssueClassifier;
import org.sonar.ce.task.projectanalysis.issue.ProtoIssueCache;
import org.sonar.ce.task.projectanalysis.notification.NotificationFactory;
import org.sonar.ce.task.projectanalysis.period.Period;
import org.sonar.ce.task.projectanalysis.period.PeriodHolderImpl;
import org.sonar.ce.task.projectanalysis.scm.Changeset;
import org.sonar.ce.task.projectanalysis.scm.ScmInfo;
import org.sonar.ce.task.projectanalysis.scm.ScmInfoRepository;
import org.sonar.ce.task.projectanalysis.source.NewLinesRepository;
import org.sonar.ce.task.step.TestComputationStepContext;
import org.sonar.core.issue.DefaultIssue;
import org.sonar.core.rule.RuleType;
import org.sonar.db.DbTester;
import org.sonar.db.newcodeperiod.NewCodePeriodType;
import org.sonar.db.protobuf.DbCommons;
import org.sonar.db.protobuf.DbIssues;
import org.sonar.db.user.UserDto;
import org.sonar.server.issue.IssueFieldsSetter;
import org.sonar.server.issue.notification.MyNewIssuesNotification;
import org.sonar.server.issue.notification.NewIssuesNotification;
import org.sonar.server.notification.NotificationService;
import org.sonar.server.project.Project;

import static java.util.Collections.emptyList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.sonar.ce.task.projectanalysis.component.Component.Type.FILE;
import static org.sonar.ce.task.projectanalysis.component.Component.Type.PROJECT;
import static org.sonar.ce.task.projectanalysis.component.ReportComponent.builder;
import static org.sonar.ce.task.projectanalysis.step.SendIssueNotificationsStep.NOTIF_TYPES;

public class SendIssueNotificationsBackdatingIT {
  private static final long ANALYSIS_TIME = 1_794_564_300_000L;
  private static final long COMMIT_TIME = ANALYSIS_TIME - 300_000L;
  private static final long PERIOD_START = ANALYSIS_TIME - 600_000L;
  private static final Component FILE_COMPONENT = builder(FILE, 11).build();
  private static final Component PROJECT_COMPONENT = builder(PROJECT, 1).setProjectVersion("current").addChildren(FILE_COMPONENT).build();

  @Rule
  public AnalysisMetadataHolderRule analysisMetadataHolder = new AnalysisMetadataHolderRule().setBranch(new DefaultBranchImpl("main"));
  @Rule
  public TreeRootHolderRule treeRootHolder = new TreeRootHolderRule().setRoot(PROJECT_COMPONENT);
  @Rule
  public TemporaryFolder temp = new TemporaryFolder();
  @Rule
  public DbTester db = DbTester.create(System2.INSTANCE);

  private final ScmInfoRepository scmRepository = mock(ScmInfoRepository.class);
  private final NewLinesRepository newLines = mock(NewLinesRepository.class);
  private final NotificationService notificationService = mock(NotificationService.class);
  private final NotificationFactory factory = mock(NotificationFactory.class);
  private final NewIssuesNotification.DetailsSupplier details = mock(NewIssuesNotification.DetailsSupplier.class);
  private final NewIssuesNotification globalNotification = new NewIssuesNotification(details);
  private final MyNewIssuesNotification personalNotification = new MyNewIssuesNotification(details);

  @Nullable
  private Period period = previousVersionPeriod();
  private DefaultIssue issue;
  private NewIssueClassifier classifier;
  private TestComputationStepContext context;

  @Before
  public void setUp() {
    analysisMetadataHolder.setAnalysisDate(new Date(ANALYSIS_TIME));
    analysisMetadataHolder.setProject(new Project(PROJECT_COMPONENT.getUuid(), PROJECT_COMPONENT.getKey(), PROJECT_COMPONENT.getName(), null, emptyList()));
    issue = createAssignedIssue();
    configureScmCommit(COMMIT_TIME);
    when(newLines.getNewLines(FILE_COMPONENT)).thenReturn(Optional.of(Set.of(1)));
    when(notificationService.hasProjectSubscribersForTypes(PROJECT_COMPONENT.getUuid(), NOTIF_TYPES)).thenReturn(true);
    when(details.getRuleDefinitionByRuleKey(issue.ruleKey())).thenReturn(Optional.of(new NewIssuesNotification.RuleDefinition("rule", "java")));
    when(details.getComponentNameByUuid(FILE_COMPONENT.getUuid())).thenReturn(Optional.of("file"));
    when(factory.newNewIssuesNotification(any())).thenReturn(globalNotification);
    when(factory.newMyNewIssuesNotification(any())).thenReturn(personalNotification);
  }

  @Test
  public void scm_backdated_issue_inside_previous_version_period_generates_both_notifications() throws Exception {
    executeNotifications();

    assertThat(issue.creationDate()).isEqualTo(new Date(COMMIT_TIME));
    assertIssueOnNewCode();
    assertBothNotificationsGenerated();
  }

  @Test
  public void issue_without_scm_inside_previous_version_period_generates_both_notifications() throws Exception {
    when(scmRepository.getScmInfo(FILE_COMPONENT)).thenReturn(Optional.empty());

    executeNotifications();

    assertThat(issue.creationDate()).isEqualTo(new Date(ANALYSIS_TIME));
    assertIssueOnNewCode();
    assertBothNotificationsGenerated();
  }

  @Test
  public void scm_backdated_issue_before_previous_version_period_does_not_generate_notifications() throws Exception {
    configureScmCommit(PERIOD_START - 1_000L);

    executeNotifications();

    assertThat(issue.creationDate()).isEqualTo(new Date(PERIOD_START - 1_000L));
    assertIssueOutsideNewCode();
    assertNoNotificationsGenerated();
  }

  @Test
  public void issue_at_period_start_does_not_generate_notifications() throws Exception {
    configureScmCommit(PERIOD_START);

    executeNotifications();

    assertThat(issue.creationDate()).isEqualTo(new Date(PERIOD_START));
    assertIssueOutsideNewCode();
    assertNoNotificationsGenerated();
  }

  @Test
  public void previously_detected_issue_inside_period_does_not_generate_notifications() throws Exception {
    issue.setNew(false).setCreationDate(new Date(COMMIT_TIME));

    executeNotifications();

    assertThat(issue.creationDate()).isEqualTo(new Date(COMMIT_TIME));
    assertIssueOnNewCode();
    assertNoNotificationsGenerated();
  }

  @Test
  public void scm_backdated_issue_on_changed_line_with_reference_branch_generates_notifications() throws Exception {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);

    executeNotifications();

    assertThat(issue.creationDate()).isEqualTo(new Date(COMMIT_TIME));
    assertIssueOnNewCode();
    assertBothNotificationsGenerated();
  }

  @Test
  public void scm_backdated_issue_on_unchanged_line_with_reference_branch_does_not_generate_notifications() throws Exception {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);
    when(newLines.getNewLines(FILE_COMPONENT)).thenReturn(Optional.of(Set.of(2)));

    executeNotifications();

    assertThat(issue.creationDate()).isEqualTo(new Date(COMMIT_TIME));
    assertIssueOutsideNewCode();
    assertNoNotificationsGenerated();
  }

  @Test
  public void scm_backdated_issue_without_period_does_not_generate_notifications() throws Exception {
    period = null;

    executeNotifications();

    assertThat(issue.creationDate()).isEqualTo(new Date(COMMIT_TIME));
    assertIssueOutsideNewCode();
    assertNoNotificationsGenerated();
  }

  @Test
  public void issue_without_scm_or_period_keeps_analysis_date_notifications() throws Exception {
    period = null;
    when(scmRepository.getScmInfo(FILE_COMPONENT)).thenReturn(Optional.empty());

    executeNotifications();

    assertThat(issue.creationDate()).isEqualTo(new Date(ANALYSIS_TIME));
    assertIssueOutsideNewCode();
    assertBothNotificationsGenerated();
  }

  @Test
  public void current_analysis_issue_on_unchanged_line_with_reference_branch_keeps_notifications() throws Exception {
    configureReferenceBranchWithoutBackdating();
    when(newLines.getNewLines(FILE_COMPONENT)).thenReturn(Optional.of(Set.of(2)));

    executeNotifications();

    assertCurrentAnalysisIssueKeepsNotifications();
  }

  @Test
  public void current_analysis_issue_without_text_range_with_reference_branch_keeps_notifications() throws Exception {
    configureReferenceBranchWithoutBackdating();
    issue.setLocations(DbIssues.Locations.getDefaultInstance());

    executeNotifications();

    assertCurrentAnalysisIssueKeepsNotifications();
  }

  @Test
  public void current_analysis_project_issue_with_reference_branch_keeps_notifications() throws Exception {
    configureReferenceBranchWithoutBackdating();
    issue.setComponentUuid(PROJECT_COMPONENT.getUuid()).setLocations(DbIssues.Locations.getDefaultInstance());
    when(details.getComponentNameByUuid(PROJECT_COMPONENT.getUuid())).thenReturn(Optional.of("project"));

    executeNotifications();

    assertCurrentAnalysisIssueKeepsNotifications();
  }

  @Test
  public void current_analysis_issue_without_new_lines_with_reference_branch_keeps_notifications() throws Exception {
    configureReferenceBranchWithoutBackdating();
    when(newLines.getNewLines(FILE_COMPONENT)).thenReturn(Optional.empty());

    executeNotifications();

    assertCurrentAnalysisIssueKeepsNotifications();
  }

  @Test
  public void reference_branch_emails_include_backdated_and_current_analysis_issues() throws Exception {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);
    DefaultIssue currentAnalysisIssue = createAssignedIssue().setKey("project-issue").setAssigneeUuid(issue.assignee())
      .setComponentUuid(PROJECT_COMPONENT.getUuid()).setLocations(DbIssues.Locations.getDefaultInstance());
    when(details.getComponentNameByUuid(PROJECT_COMPONENT.getUuid())).thenReturn(Optional.of("project"));

    executeNotifications(currentAnalysisIssue);

    assertThat(issue.creationDate()).isEqualTo(new Date(COMMIT_TIME));
    assertThat(currentAnalysisIssue.creationDate()).isEqualTo(new Date(ANALYSIS_TIME));
    assertIssueOnNewCode();
    assertThat(classifier.isNew(PROJECT_COMPONENT, currentAnalysisIssue)).isFalse();
    assertNotificationCounts(1);
    verify(notificationService).deliver(globalNotification);
    verify(notificationService).deliver(personalNotification);
    assertNotificationPayloads(2, "ALL");
  }

  @Test
  public void reference_branch_uses_new_code_filter_when_current_and_backdated_issues_are_all_on_new_code() throws Exception {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);
    Component otherFile = builder(FILE, 12).build();
    treeRootHolder.setRoot(builder(PROJECT, 1).setProjectVersion("current").addChildren(FILE_COMPONENT, otherFile).build());
    DefaultIssue currentAnalysisIssue = createAssignedIssue().setKey("current-issue").setAssigneeUuid(issue.assignee())
      .setComponentUuid(otherFile.getUuid());
    when(scmRepository.getScmInfo(otherFile)).thenReturn(Optional.empty());
    when(newLines.getNewLines(otherFile)).thenReturn(Optional.of(Set.of(1)));
    when(details.getComponentNameByUuid(otherFile.getUuid())).thenReturn(Optional.of("other file"));

    executeNotifications(currentAnalysisIssue);

    assertThat(currentAnalysisIssue.creationDate()).isEqualTo(new Date(ANALYSIS_TIME));
    assertThat(classifier.isNew(otherFile, currentAnalysisIssue)).isTrue();
    assertNotificationPayloads(2, "NEW_CODE");
  }

  @Test
  public void reference_branch_selects_filters_for_each_assignee_independently() throws Exception {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);
    DefaultIssue currentAnalysisIssue = createAssignedIssue().setKey("project-issue")
      .setComponentUuid(PROJECT_COMPONENT.getUuid()).setLocations(DbIssues.Locations.getDefaultInstance());
    when(details.getComponentNameByUuid(PROJECT_COMPONENT.getUuid())).thenReturn(Optional.of("project"));
    when(factory.newMyNewIssuesNotification(any())).thenAnswer(invocation -> new MyNewIssuesNotification(details));

    executeNotifications(currentAnalysisIssue);

    assertThat(globalNotification.getFieldValue("issueFilter")).isEqualTo("ALL");
    assertThat(globalNotification.getFieldValue("ISSUE.count")).isEqualTo("2");
    ArgumentCaptor<MyNewIssuesNotification> personalNotifications = ArgumentCaptor.forClass(MyNewIssuesNotification.class);
    verify(notificationService, times(2)).deliver(personalNotifications.capture());
    String backdatedAssigneeLogin = db.getDbClient().userDao().selectByUuid(db.getSession(), issue.assignee()).getLogin();
    assertThat(personalNotifications.getAllValues()).hasSize(2).allSatisfy(notification -> {
      assertThat(notification.getFieldValue("ISSUE.count")).isEqualTo("1");
      assertThat(notification.getFieldValue("issueFilter"))
        .isEqualTo(backdatedAssigneeLogin.equals(notification.getAssignee()) ? "NEW_CODE" : "ANALYSIS_DATE");
    });
  }

  @Test
  public void backdated_issue_without_component_uuid_does_not_generate_notifications() throws Exception {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);
    issue.setComponentUuid(null).setCreationDate(new Date(COMMIT_TIME));

    executeCachedNotifications(List.of(issue));

    assertNoNotificationsGenerated();
  }

  @Test
  public void backdated_issue_with_unknown_component_uuid_does_not_generate_notifications() throws Exception {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);
    issue.setComponentUuid("unknown-component").setCreationDate(new Date(COMMIT_TIME));

    executeCachedNotifications(List.of(issue));

    assertNoNotificationsGenerated();
  }

  @Test
  public void current_analysis_issue_without_component_uuid_keeps_analysis_date_notifications() throws Exception {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);
    issue.setComponentUuid(null);

    executeCachedNotifications(List.of(issue));

    assertBothNotificationsGenerated();
  }

  @Test
  public void current_analysis_issue_with_unknown_component_uuid_keeps_analysis_date_notifications() throws Exception {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);
    issue.setComponentUuid("unknown-component");
    when(details.getComponentNameByUuid("unknown-component")).thenReturn(Optional.of("file outside analysis tree"));

    executeCachedNotifications(List.of(issue));

    assertBothNotificationsGenerated();
  }

  private void configureReferenceBranchWithoutBackdating() {
    period = new Period(NewCodePeriodType.REFERENCE_BRANCH.name(), "main", null);
    when(scmRepository.getScmInfo(FILE_COMPONENT)).thenReturn(Optional.empty());
  }

  private void assertCurrentAnalysisIssueKeepsNotifications() {
    assertThat(issue.creationDate()).isEqualTo(new Date(ANALYSIS_TIME));
    assertThat(classifier.isNew(treeRootHolder.getComponentByUuid(issue.componentUuid()), issue)).isFalse();
    assertBothNotificationsGenerated();
  }

  private static Period previousVersionPeriod() {
    return new Period(NewCodePeriodType.PREVIOUS_VERSION.name(), "previous", PERIOD_START);
  }

  private DefaultIssue createAssignedIssue() {
    UserDto assignee = db.users().insertUser();
    return new DefaultIssue().setKey("issue").setProjectKey("project").setStatus("OPEN")
      .setProjectUuid(PROJECT_COMPONENT.getUuid()).setComponentUuid(FILE_COMPONENT.getUuid()).setComponentKey("file")
      .setRuleKey(RuleKey.of("repo", "rule")).setNew(true).setType(RuleType.BUG).setEffort(Duration.create(100L))
      .setAssigneeUuid(assignee.getUuid()).setCreationDate(new Date(ANALYSIS_TIME))
      .setLocations(DbIssues.Locations.newBuilder().setTextRange(DbCommons.TextRange.newBuilder().setStartLine(1).setEndLine(1)).build());
  }

  private void configureScmCommit(long commitTime) {
    ScmInfo scmInfo = mock(ScmInfo.class);
    when(scmRepository.getScmInfo(FILE_COMPONENT)).thenReturn(Optional.of(scmInfo));
    when(scmInfo.hasChangesetForLine(1)).thenReturn(true);
    when(scmInfo.getChangesetForLine(1)).thenReturn(Changeset.newChangesetBuilder().setDate(commitTime).setRevision("commit").build());
  }

  private void executeNotifications(DefaultIssue... additionalIssues) throws Exception {
    List<DefaultIssue> detectedIssues = new ArrayList<>();
    detectedIssues.add(issue);
    detectedIssues.addAll(List.of(additionalIssues));
    IssueCreationDateCalculator calculator = new IssueCreationDateCalculator(analysisMetadataHolder, scmRepository, new IssueFieldsSetter());
    for (DefaultIssue detectedIssue : detectedIssues) {
      calculator.onIssue(treeRootHolder.getComponentByUuid(detectedIssue.componentUuid()), detectedIssue);
    }
    executeCachedNotifications(detectedIssues);
  }

  private void executeCachedNotifications(List<DefaultIssue> detectedIssues) throws Exception {
    PeriodHolderImpl periods = new PeriodHolderImpl();
    periods.setPeriod(period);
    classifier = new NewIssueClassifier(newLines, periods, analysisMetadataHolder);
    ProtoIssueCache protoIssueCache = new ProtoIssueCache(temp.newFile(), System2.INSTANCE);
    try (var appender = protoIssueCache.newAppender()) {
      detectedIssues.forEach(appender::append);
    }
    SendIssueNotificationsStep underTest = new SendIssueNotificationsStep(protoIssueCache, treeRootHolder, notificationService,
      analysisMetadataHolder, factory, db.getDbClient(), classifier);
    context = new TestComputationStepContext();

    underTest.execute(context);
  }

  private void assertIssueOnNewCode() {
    assertThat(classifier.isNew(FILE_COMPONENT, issue)).isTrue();
  }

  private void assertIssueOutsideNewCode() {
    assertThat(classifier.isNew(FILE_COMPONENT, issue)).isFalse();
  }

  private void assertNoNotificationsGenerated() {
    assertNotificationCounts(0);
    verify(notificationService, never()).deliverEmails(anyCollection());
    verify(notificationService, never()).deliver(any(Notification.class));
  }

  private void assertBothNotificationsGenerated() {
    assertNotificationCounts(1);
    verify(notificationService).deliver(globalNotification);
    verify(notificationService).deliver(personalNotification);
    assertNotificationPayloads(1, issue.creationDate().getTime() >= ANALYSIS_TIME ? "ANALYSIS_DATE" : "NEW_CODE");
  }

  private void assertNotificationPayloads(int expectedIssueCount, String expectedFilter) {
    for (NewIssuesNotification notification : new NewIssuesNotification[] {globalNotification, personalNotification}) {
      assertThat(notification.getFieldValue("ISSUE.count")).isEqualTo(Integer.toString(expectedIssueCount));
      assertThat(notification.getFieldValue("issueFilter")).isEqualTo(expectedFilter);
    }
  }

  private void assertNotificationCounts(int expectedNotifications) {
    assertThat(context.getStatistics().getAll())
      .containsEntry("newIssuesNotifs", expectedNotifications)
      .containsEntry("myNewIssuesNotifs", expectedNotifications)
      .containsEntry("changesNotifs", 0);
  }
}
