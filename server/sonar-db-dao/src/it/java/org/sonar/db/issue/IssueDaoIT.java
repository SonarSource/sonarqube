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
package org.sonar.db.issue;

import java.security.SecureRandom;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import org.apache.ibatis.cursor.Cursor;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.sonar.api.issue.Issue;
import org.sonar.api.issue.impact.Severity;
import org.sonar.api.issue.impact.SoftwareQuality;
import org.sonar.api.rule.RuleKey;
import org.sonar.api.rules.CleanCodeAttribute;
import org.sonar.api.utils.System2;
import org.sonar.core.issue.FieldDiffs;
import org.sonar.core.issue.IssueProducer;
import org.sonar.core.rule.RuleType;
import org.sonar.db.DbSession;
import org.sonar.db.DbTester;
import org.sonar.db.Pagination;
import org.sonar.db.RowNotFoundException;
import org.sonar.db.component.BranchDto;
import org.sonar.db.component.BranchType;
import org.sonar.db.component.ComponentDto;
import org.sonar.db.component.ComponentQualifiers;
import org.sonar.db.component.ComponentTesting;
import org.sonar.db.component.ProjectData;
import org.sonar.db.protobuf.DbCommons;
import org.sonar.db.protobuf.DbIssues;
import org.sonar.db.rule.RuleDto;
import org.sonar.db.rule.RuleTesting;
import org.sonar.db.user.UserDto;
import org.sonarsource.history.model.IssueCountDimension;
import org.sonarsource.history.model.IssueCountDimensionKey;

import static java.util.Arrays.asList;
import static java.util.Collections.emptyList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.AssertionsForClassTypes.tuple;
import static org.sonar.api.issue.Issue.RESOLUTION_FALSE_POSITIVE;
import static org.sonar.api.issue.Issue.RESOLUTION_FIXED;
import static org.sonar.api.issue.Issue.RESOLUTION_WONT_FIX;
import static org.sonar.api.issue.Issue.STATUS_CLOSED;
import static org.sonar.api.issue.Issue.STATUS_CONFIRMED;
import static org.sonar.api.issue.Issue.STATUS_IN_SANDBOX;
import static org.sonar.api.issue.Issue.STATUS_OPEN;
import static org.sonar.api.issue.Issue.STATUS_REOPENED;
import static org.sonar.api.issue.Issue.STATUS_RESOLVED;
import static org.sonar.api.issue.Issue.STATUS_REVIEWED;
import static org.sonar.api.issue.Issue.STATUS_TO_REVIEW;
import static org.sonar.api.issue.impact.Severity.BLOCKER;
import static org.sonar.api.issue.impact.Severity.HIGH;
import static org.sonar.api.issue.impact.Severity.INFO;
import static org.sonar.api.issue.impact.Severity.LOW;
import static org.sonar.api.issue.impact.Severity.MEDIUM;
import static org.sonar.api.issue.impact.SoftwareQuality.MAINTAINABILITY;
import static org.sonar.api.issue.impact.SoftwareQuality.RELIABILITY;
import static org.sonar.api.issue.impact.SoftwareQuality.SECURITY;
import static org.sonar.db.component.BranchType.BRANCH;
import static org.sonar.db.component.BranchType.PULL_REQUEST;
import static org.sonar.db.component.ComponentTesting.newFileDto;
import static org.sonar.db.issue.IssueListQuery.IssueListQueryBuilder.newIssueListQueryBuilder;
import static org.sonar.db.issue.IssueTesting.generateIssues;
import static org.sonar.db.issue.IssueTesting.newCodeReferenceIssue;
import static org.sonar.db.protobuf.DbIssues.MessageFormattingType.CODE;

class IssueDaoIT {

  private static final String PROJECT_UUID = "prj_uuid";
  private static final String PROJECT_KEY = "prj_key";
  private static final String FILE_UUID = "file_uuid";
  private static final String FILE_KEY = "file_key";
  private static final RuleDto RULE = RuleTesting.newXooX1();
  private static final String ISSUE_KEY1 = "I1";
  private static final String ISSUE_KEY2 = "I2";
  private static final String TEST_CONTEXT_KEY = "test_context_key";
  private static final String USER_LOGIN = "user_login";

  private static final Random RANDOM = new SecureRandom();

  private static final RuleType[] RULE_TYPES_EXCEPT_HOTSPOT = Stream.of(RuleType.values())
    .filter(r -> r != RuleType.SECURITY_HOTSPOT)
    .toArray(RuleType[]::new);
  private static final DbIssues.MessageFormattings MESSAGE_FORMATTING = DbIssues.MessageFormattings.newBuilder()
    .addMessageFormatting(DbIssues.MessageFormatting.newBuilder()
      .setStart(0)
      .setEnd(4)
      .setType(CODE)
      .build())
    .build();

  @RegisterExtension
  private final DbTester db = DbTester.create(System2.INSTANCE);

  private final IssueDao underTest = db.getDbClient().issueDao();

  private ComponentDto projectDto;
  private ProjectData projectData;
  private UserDto userDto;

  @BeforeEach
  void setup() {
    db.countSql(db.getSession(), "select count(1) from rules_default_impacts");

    db.rules().insert(RULE.setIsExternal(true));
    projectData = db.components().insertPrivateProject(t -> t.setUuid(PROJECT_UUID).setKey(PROJECT_KEY));
    projectDto = projectData.getMainBranchComponent();
    db.components().insertComponent(newFileDto(projectDto).setUuid(FILE_UUID).setKey(FILE_KEY));
    userDto = db.users().insertUser(USER_LOGIN);
  }

  @Test
  void selectSourceRedactionIssues_whenRequestedComponentHasScopedSecretIssues_shouldReturnOnlyIssuesForThatComponent() {
    ComponentDto selectedFile = db.components().insertComponent(newFileDto(projectDto));
    ComponentDto otherFile = db.components().insertComponent(newFileDto(projectDto));
    RuleDto s6437Rule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S6437"));
    RuleDto s2068Rule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S2068"));
    RuleDto secretsRule = db.rules().insert(r -> r.setRepositoryKey("secrets").setRuleKey("S6689"));
    RuleDto unrelatedRule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S0001"));

    db.issues().insert(s6437Rule, projectDto, selectedFile, issue -> issue.setKee("s6437-on-selected-file"));
    db.issues().insert(s2068Rule, projectDto, selectedFile, issue -> issue.setKee("s2068-on-selected-file"));
    db.issues().insert(secretsRule, projectDto, selectedFile, issue -> issue.setKee("secrets-on-selected-file"));
    db.issues().insert(unrelatedRule, projectDto, selectedFile, issue -> issue.setKee("unrelated-on-selected-file"));
    db.issues().insert(s6437Rule, projectDto, otherFile, issue -> issue.setKee("s6437-on-other-file"));
    db.commit();

    List<IssueDto> result = underTest.selectSourceRedactionIssues(
      db.getSession(), selectedFile.uuid(), Set.of("S2068", "S6418", "S6437"));

    assertThat(result).extracting(IssueDto::getComponentUuid, IssueDto::getRuleRepo,
      issue -> issue.getRuleKey().rule())
      .containsExactlyInAnyOrder(
        tuple(selectedFile.uuid(), "java", "S6437"),
        tuple(selectedFile.uuid(), "java", "S2068"),
        tuple(selectedFile.uuid(), "secrets", "S6689"));
  }

  @Test
  void selectByKeyOrFail() {
    prepareTables();
    IssueDto expected = new IssueDto()
      .setKee(ISSUE_KEY1)
      .setComponentUuid(FILE_UUID)
      .setProjectUuid(PROJECT_UUID)
      .setBranchUuid(projectDto.branchUuid())
      .setRuleUuid(RULE.getUuid())
      .setLanguage(Optional.ofNullable(RULE.getLanguage()).orElseGet(() -> fail("Rule language should not be null here")))
      .setSeverity("BLOCKER")
      .setType(2)
      .setManualSeverity(false)
      .setMessage("the message")
      .setRuleDescriptionContextKey(TEST_CONTEXT_KEY)
      .setRuleCleanCodeAttribute(RULE.getCleanCodeAttribute())
      .setLine(500)
      .setEffort(10L)
      .setGap(3.14)
      .setStatus("RESOLVED")
      .setResolution("FIXED")
      .setChecksum("123456789")
      .setAuthorLogin("morgan")
      .setAssigneeUuid(userDto.getUuid())
      .setAssigneeLogin(USER_LOGIN)
      .setCreatedAt(1_440_000_000_000L)
      .setUpdatedAt(1_440_000_000_000L)
      .setRule(RULE)
      .setComponentKey(FILE_KEY)
      .setProjectKey(PROJECT_KEY)
      .setExternal(true)
      .setTags(List.of("tag1", "tag2"))
      .setInternalTags(List.of("internalTag1", "internalTag2"))
      .setCodeVariants(List.of("variant1", "variant2"))
      .setQuickFixAvailable(false)
      .setMessageFormattings(MESSAGE_FORMATTING)
      .setIssueProducer(IssueProducer.SCANNER);

    IssueDto issue = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);

    assertThat(issue).usingRecursiveComparison()
      .ignoringFields("filePath", "issueCreationDate", "issueUpdateDate", "issueCloseDate", "cleanCodeAttribute", "impacts",
        "ruleDefaultImpacts")
      .isEqualTo(expected);
    assertThat(issue.parseMessageFormattings()).isEqualTo(MESSAGE_FORMATTING);
    assertThat(issue.getIssueCreationDate()).isNotNull();
    assertThat(issue.getIssueUpdateDate()).isNotNull();
    assertThat(issue.getIssueCloseDate()).isNotNull();
    assertThat(issue.getRuleRepo()).isEqualTo(RULE.getRepositoryKey());
    assertThat(issue.getRule()).isEqualTo(RULE.getRuleKey());
    assertThat(issue.getEffectiveCleanCodeAttribute()).isEqualTo(RULE.getCleanCodeAttribute());
    assertThat(issue.parseLocations()).isNull();
    assertThat(issue.getIssueProducer()).isEqualTo(IssueProducer.SCANNER);
    assertThat(issue.getImpacts())
      .extracting(ImpactDto::getSeverity, ImpactDto::getSoftwareQuality, ImpactDto::isManualSeverity)
      .containsExactlyInAnyOrder(
        tuple(MEDIUM, RELIABILITY, false),
        tuple(LOW, SECURITY, false));
    assertThat(issue.getRuleDefaultImpacts())
      .extracting(ImpactDto::getSeverity, ImpactDto::getSoftwareQuality)
      .containsExactlyInAnyOrder(tuple(HIGH, MAINTAINABILITY));
  }

  @Test
  void selectByKeyOrFail_fails_if_key_not_found() {
    prepareTables();
    DbSession session = db.getSession();
    assertThatThrownBy(() -> underTest.selectOrFailByKey(session, "DOES_NOT_EXIST"))
      .isInstanceOf(RowNotFoundException.class)
      .hasMessage("Issue with key 'DOES_NOT_EXIST' does not exist");
  }

  @Test
  void selectByKeys() {
    // contains I1 and I2
    prepareTables();

    List<IssueDto> issues = underTest.selectByKeys(db.getSession(), asList("I1", "I2", "I3"));

    assertThat(issues).extracting(IssueDto::getKey).containsExactlyInAnyOrder("I1", "I2");
    assertThat(issues).filteredOn(issueDto -> issueDto.getKey().equals("I1"))
      .extracting(IssueDto::getAssigneeLogin)
      .containsExactly(USER_LOGIN);
    assertThat(issues).filteredOn(issueDto -> issueDto.getKey().equals("I1"))
      .extracting(IssueDto::getImpacts)
      .flatMap(issueImpactDtos -> issueImpactDtos)
      .extracting(ImpactDto::getSeverity, ImpactDto::getSoftwareQuality)
      .containsExactlyInAnyOrder(
        tuple(MEDIUM, RELIABILITY),
        tuple(LOW, SECURITY));
  }

  @Test
  void scrollIssues_shouldReturnNonResolvedIssues() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("repo1").setRuleKey("rule1"));

    ComponentDto branchA = db.components().insertProjectBranch(project, b -> b.setKey("branchA"));
    ComponentDto fileA = db.components().insertComponent(newFileDto(branchA));

    insertBranchIssue(branchA, fileA, rule, "id1", "OPEN", null, "MAJOR", 1000L);
    insertBranchIssue(branchA, fileA, rule, "id2", "OPEN", null, "BLOCKER", 1000L);
    insertBranchIssue(branchA, fileA, rule, "id3", "CLOSED", null, "MAJOR", 1000L);
    insertBranchIssue(branchA, fileA, rule, "id4", "RESOLVED", "resolved", "MAJOR", 1000L);

    Cursor<IssueStatsDto> cursor = underTest.scrollIssuesForIssueStats(db.getSession(), branchA.branchUuid());
    List<IssueStatsDto> issues = new LinkedList<>();
    cursor.forEach(issues::add);

    assertThat(issues)
      .extracting(IssueStatsDto::getRepositoryKey, IssueStatsDto::getRuleKey, IssueStatsDto::getIssueType,
        IssueStatsDto::getStatus, IssueStatsDto::getResolution, IssueStatsDto::getSeverity)
      .containsOnly(
        tuple("repo1", "rule1", 1, "OPEN", null, "MAJOR"),
        tuple("repo1", "rule1", 1, "OPEN", null, "BLOCKER")
        );
  }

  @Test
  void scrollIssuesForIssueStats_shouldReturnTheCorrectMqrRating() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("repo1").setRuleKey("rule1"));

    ComponentDto branchA = db.components().insertProjectBranch(project, b -> b.setKey("branchA"));
    ComponentDto fileA = db.components().insertComponent(newFileDto(branchA));

    db.issues().insert(rule, branchA, fileA, i -> i.setKee("issue" + "id1")
      .setStatus("OPEN")
      .setResolution(null)
      .setType(rule.getType())
      .addImpact(new ImpactDto().setSoftwareQuality(SECURITY).setSeverity(LOW))
      .setSeverity("MAJOR"));
    db.issues().insert(rule, branchA, fileA, i -> i.setKee("issue" + "id2")
      .setStatus("OPEN")
      .setResolution(null)
      .setType(rule.getType())
      .addImpact(new ImpactDto().setSoftwareQuality(SECURITY).setSeverity(MEDIUM))
      .setSeverity("BLOCKER"));

    Cursor<IssueStatsDto> cursor = underTest.scrollIssuesForIssueStats(db.getSession(), branchA.branchUuid());
    List<IssueStatsDto> issues = new LinkedList<>();
    cursor.forEach(issues::add);

    assertThat(issues)
      .hasSize(2)
      .extracting(IssueStatsDto::getMqrSeverity)
      .containsOnly("LOW", "MEDIUM");
  }

  @Test
  void scrollIssuesForIssueStats_shouldReturnNullMqrRatingWhenImpactIsNotSupported() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("repo1").setRuleKey("rule1"));

    ComponentDto branchA = db.components().insertProjectBranch(project, b -> b.setKey("branchA"));
    ComponentDto fileA = db.components().insertComponent(newFileDto(branchA));

    insertBranchIssue(branchA, fileA, rule, "id1", "OPEN", null, "MAJOR", 1000L);
    insertBranchIssue(branchA, fileA, rule, "id2", "OPEN", null, "BLOCKER", 1000L);
    insertBranchIssue(branchA, fileA, rule, "id3", "OPEN", null, "BLOCKER", 1000L);

    Cursor<IssueStatsDto> cursor = underTest.scrollIssuesForIssueStats(db.getSession(), branchA.branchUuid());
    List<IssueStatsDto> issues = new LinkedList<>();
    cursor.forEach(issues::add);

    assertThat(issues)
      .hasSize(3)
      .extracting(IssueStatsDto::getMqrSeverity)
      .containsOnly(null, null, null);
  }

  @Test
  void selectIssueCountDimensionsForBranches_shouldGroupNonClosedIssuesByDimensionAndComputeIssueType() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto bugRule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S1234").setType(RuleType.BUG)
      .addDefaultImpact(new ImpactDto().setSoftwareQuality(RELIABILITY).setSeverity(MEDIUM)));
    RuleDto codeSmellRule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S5678").setType(RuleType.CODE_SMELL));

    ComponentDto branch = db.components().insertProjectBranch(project, b -> b.setKey("branchA"));
    ComponentDto file = db.components().insertComponent(newFileDto(branch));
    ComponentDto testFile = db.components().insertComponent(newFileDto(branch).setQualifier(ComponentQualifiers.UNIT_TEST_FILE));

    // two OPEN bugs sharing the same dimension: must be counted together, not as two rows. IssueTesting.newIssue
    // always attaches a MAINTAINABILITY override, so these already have an issue-level impact and (all-or-nothing)
    // must NOT fall back to the rule's RELIABILITY default below
    db.issues().insert(bugRule, branch, file, i -> i.setKee("bug-open-1").setType(bugRule.getType()).setStatus("OPEN").setResolution(null).setSeverity("MAJOR"));
    db.issues().insert(bugRule, branch, file, i -> i.setKee("bug-open-2").setType(bugRule.getType()).setStatus("OPEN").setResolution(null).setSeverity("MAJOR"));

    // a different issue type on the same rule-independent dimension: must stay a separate row (regression test for the
    // `type`/`issueType` MyBatis alias mismatch, which used to collapse every type into issueType=0)
    db.issues().insert(codeSmellRule, branch, file, i -> i.setKee("smell-open").setType(codeSmellRule.getType()).setStatus("OPEN").setResolution(null).setSeverity("MINOR"));

    // a CLOSED issue: must be excluded entirely
    db.issues().insert(bugRule, branch, file, i -> i.setKee("bug-closed").setType(bugRule.getType()).setStatus("CLOSED").setResolution("FIXED").setSeverity("MAJOR"));

    // a unit-test-file issue with an issue-level impact override: codeScope must be TEST and the override must win over the rule default
    db.issues().insert(bugRule, branch, testFile, i -> i.setKee("bug-test-file").setType(bugRule.getType()).setStatus("OPEN").setResolution(null).setSeverity("MAJOR")
      .addImpact(new ImpactDto().setSoftwareQuality(RELIABILITY).setSeverity(HIGH)));

    Map<IssueCountDimensionKey, Integer> counts = underTest.selectIssueCountDimensionsForBranches(db.getSession(), List.of(branch.branchUuid()));

    assertThat(counts).containsOnly(
      Map.entry(dimensionKey("MAIN", "MAJOR", "OPEN", "OPEN", RuleType.BUG, "java:S1234", Map.of("MAINTAINABILITY", "HIGH")), 2),
      Map.entry(dimensionKey("MAIN", "MINOR", "OPEN", "OPEN", RuleType.CODE_SMELL, "java:S5678", Map.of("MAINTAINABILITY", "HIGH")), 1),
      Map.entry(dimensionKey("TEST", "MAJOR", "OPEN", "OPEN", RuleType.BUG, "java:S1234", Map.of("MAINTAINABILITY", "HIGH", "RELIABILITY", "HIGH")), 1));
  }

  @Test
  void selectIssueCountDimensionsForBranches_shouldComputeIssueStatusAndExcludeSecurityHotspots() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S1234").setType(RuleType.BUG));
    RuleDto hotspotRule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S9999").setType(RuleType.SECURITY_HOTSPOT));
    ComponentDto branch = db.components().insertProjectBranch(project, b -> b.setKey("branchB"));
    ComponentDto file = db.components().insertComponent(newFileDto(branch));

    db.issues().insert(rule, branch, file, i -> i.setKee("false-positive").setType(rule.getType())
      .setStatus("RESOLVED").setResolution("FALSE-POSITIVE").setSeverity("MAJOR"));
    db.issues().insert(rule, branch, file, i -> i.setKee("accepted").setType(rule.getType())
      .setStatus("RESOLVED").setResolution("WONTFIX").setSeverity("MAJOR"));
    db.issues().insert(rule, branch, file, i -> i.setKee("reopened").setType(rule.getType())
      .setStatus("REOPENED").setResolution(null).setSeverity("MAJOR"));
    db.issues().insert(hotspotRule, branch, file, i -> i.setKee("reviewed-hotspot").setType(hotspotRule.getType())
      .setStatus("REVIEWED").setResolution("FIXED").setSeverity("MAJOR"));

    Map<IssueCountDimensionKey, Integer> counts = underTest.selectIssueCountDimensionsForBranches(db.getSession(), List.of(branch.branchUuid()));

    Map<String, String> impacts = Map.of("MAINTAINABILITY", "HIGH");
    assertThat(counts).containsOnly(
      Map.entry(dimensionKey("MAIN", "MAJOR", "FALSE_POSITIVE", "RESOLVED", RuleType.BUG, "java:S1234", impacts), 1),
      Map.entry(dimensionKey("MAIN", "MAJOR", "ACCEPTED", "RESOLVED", RuleType.BUG, "java:S1234", impacts), 1),
      Map.entry(dimensionKey("MAIN", "MAJOR", "OPEN", "REOPENED", RuleType.BUG, "java:S1234", impacts), 1));
  }

  @Test
  void selectIssueCountDimensionsForBranches_shouldSumCountsAcrossBranchesInASingleQuery() {
    ComponentDto projectA = db.components().insertPrivateProject().getMainBranchComponent();
    ComponentDto projectB = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto bugRule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S1234").setType(RuleType.BUG));

    ComponentDto branchA = db.components().insertProjectBranch(projectA, b -> b.setKey("branchA"));
    ComponentDto fileA = db.components().insertComponent(newFileDto(branchA));
    db.issues().insert(bugRule, branchA, fileA, i -> i.setKee("bug-a").setType(bugRule.getType()).setStatus("OPEN").setResolution(null).setSeverity("MAJOR"));

    ComponentDto branchB = db.components().insertProjectBranch(projectB, b -> b.setKey("branchB"));
    ComponentDto fileB = db.components().insertComponent(newFileDto(branchB));
    db.issues().insert(bugRule, branchB, fileB, i -> i.setKee("bug-b").setType(bugRule.getType()).setStatus("OPEN").setResolution(null).setSeverity("MAJOR"));

    Map<IssueCountDimensionKey, Integer> counts = underTest.selectIssueCountDimensionsForBranches(db.getSession(),
      List.of(branchA.branchUuid(), branchB.branchUuid()));

    assertThat(counts).containsOnly(
      Map.entry(dimensionKey("MAIN", "MAJOR", "OPEN", "OPEN", RuleType.BUG, "java:S1234", Map.of("MAINTAINABILITY", "HIGH")), 2));
  }

  @Test
  void selectIssueCountDimensionsForBranches_shouldNotFallBackToRuleDefaultsForQualitiesTheIssueDidNotOverride() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S1234").setType(RuleType.BUG)
      .replaceAllDefaultImpacts(List.of(
        new ImpactDto().setSoftwareQuality(MAINTAINABILITY).setSeverity(MEDIUM),
        new ImpactDto().setSoftwareQuality(SECURITY).setSeverity(MEDIUM),
        new ImpactDto().setSoftwareQuality(RELIABILITY).setSeverity(MEDIUM))));
    ComponentDto branch = db.components().insertProjectBranch(project, b -> b.setKey("branchC"));
    ComponentDto file = db.components().insertComponent(newFileDto(branch));

    // the issue overrides only MAINTAINABILITY: SECURITY/RELIABILITY must stay absent, not fall back to the
    // rule's MEDIUM defaults for those two qualities (all-or-nothing, mirroring IssueDto#getEffectiveImpacts)
    db.issues().insert(rule, branch, file, i -> i.setKee("partial-override").setType(rule.getType()).setStatus("OPEN").setResolution(null).setSeverity("MAJOR")
      .replaceAllImpacts(List.of(new ImpactDto().setSoftwareQuality(MAINTAINABILITY).setSeverity(HIGH))));

    Map<IssueCountDimensionKey, Integer> counts = underTest.selectIssueCountDimensionsForBranches(db.getSession(), List.of(branch.branchUuid()));

    assertThat(counts).containsOnly(
      Map.entry(dimensionKey("MAIN", "MAJOR", "OPEN", "OPEN", RuleType.BUG, "java:S1234", Map.of("MAINTAINABILITY", "HIGH")), 1));
  }

  @ParameterizedTest
  @EnumSource(SoftwareQuality.class)
  void selectIssueCountDimensionsForBranches_whenOneQualityIsOverridden_shouldCountEachIssueOnceAndIgnoreOtherDefaults(SoftwareQuality quality) {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S1234").setType(RuleType.BUG)
      .replaceAllDefaultImpacts(List.of(
        new ImpactDto().setSoftwareQuality(MAINTAINABILITY).setSeverity(MEDIUM),
        new ImpactDto().setSoftwareQuality(SECURITY).setSeverity(MEDIUM),
        new ImpactDto().setSoftwareQuality(RELIABILITY).setSeverity(MEDIUM))));
    ComponentDto branch = db.components().insertProjectBranch(project);
    ComponentDto file = db.components().insertComponent(newFileDto(branch));
    for (int i = 0; i < 2; i++) {
      db.issues().insert(rule, branch, file, issue -> issue.setType(rule.getType()).setStatus(STATUS_OPEN).setResolution(null).setSeverity("MAJOR")
        .replaceAllImpacts(List.of(new ImpactDto().setSoftwareQuality(quality).setSeverity(HIGH))));
    }

    Map<IssueCountDimensionKey, Integer> counts = underTest.selectIssueCountDimensionsForBranches(db.getSession(), List.of(branch.branchUuid()));

    assertThat(counts).containsOnly(
      Map.entry(dimensionKey("MAIN", "MAJOR", "OPEN", "OPEN", RuleType.BUG, "java:S1234", Map.of(quality.name(), "HIGH")), 2));
  }

  @Test
  void selectIssueCountDimensionsForBranches_shouldFallBackToRuleDefaultsWhenIssueHasNoImpactsAtAll() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S1234").setType(RuleType.BUG)
      .replaceAllDefaultImpacts(List.of(
        new ImpactDto().setSoftwareQuality(MAINTAINABILITY).setSeverity(MEDIUM),
        new ImpactDto().setSoftwareQuality(RELIABILITY).setSeverity(LOW))));
    ComponentDto branch = db.components().insertProjectBranch(project, b -> b.setKey("branchD"));
    ComponentDto file = db.components().insertComponent(newFileDto(branch));

    // IssueTesting.newIssue always attaches a MAINTAINABILITY override; clear it so this issue truly has no
    // impacts of its own and must fall back to every one of the rule's defaults
    db.issues().insert(rule, branch, file, i -> i.setKee("no-override").setType(rule.getType()).setStatus("OPEN").setResolution(null).setSeverity("MAJOR")
      .replaceAllImpacts(List.of()));

    Map<IssueCountDimensionKey, Integer> counts = underTest.selectIssueCountDimensionsForBranches(db.getSession(), List.of(branch.branchUuid()));

    assertThat(counts).containsOnly(
      Map.entry(dimensionKey("MAIN", "MAJOR", "OPEN", "OPEN", RuleType.BUG, "java:S1234", Map.of("MAINTAINABILITY", "MEDIUM", "RELIABILITY", "LOW")), 1));
  }

  @Test
  void selectIssueCountDimensionsForBranches_whenNeitherIssueNorRuleHasImpacts_shouldReturnNoImpacts() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S1234").setType(RuleType.BUG).replaceAllDefaultImpacts(List.of()));
    ComponentDto branch = db.components().insertProjectBranch(project);
    ComponentDto file = db.components().insertComponent(newFileDto(branch));
    db.issues().insert(rule, branch, file, i -> i.setType(rule.getType()).setStatus(STATUS_OPEN).setResolution(null).setSeverity("MAJOR")
      .replaceAllImpacts(List.of()));

    Map<IssueCountDimensionKey, Integer> counts = underTest.selectIssueCountDimensionsForBranches(db.getSession(), List.of(branch.branchUuid()));

    assertThat(counts).containsOnly(Map.entry(dimensionKey("MAIN", "MAJOR", "OPEN", "OPEN", RuleType.BUG, "java:S1234", Map.of()), 1));
  }

  @Test
  void selectIssueCountDimensionsForBranches_whenIssueRuleIsMissing_shouldNotCountIt() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("java").setRuleKey("S1234").setType(RuleType.BUG).replaceAllDefaultImpacts(List.of()));
    RuleDto missingRule = RuleTesting.newRule().setType(RuleType.BUG);
    ComponentDto branch = db.components().insertProjectBranch(project);
    ComponentDto file = db.components().insertComponent(newFileDto(branch));
    db.issues().insert(rule, branch, file, i -> i.setType(rule.getType()).setStatus(STATUS_OPEN).setResolution(null).setSeverity("MAJOR")
      .replaceAllImpacts(List.of()));
    db.issues().insert(missingRule, branch, file, i -> i.setType(missingRule.getType()).setStatus(STATUS_OPEN).setResolution(null).setSeverity("MAJOR")
      .replaceAllImpacts(List.of()));

    Map<IssueCountDimensionKey, Integer> counts = underTest.selectIssueCountDimensionsForBranches(db.getSession(), List.of(branch.branchUuid()));

    assertThat(counts).containsOnly(Map.entry(dimensionKey("MAIN", "MAJOR", "OPEN", "OPEN", RuleType.BUG, "java:S1234", Map.of()), 1));
  }

  @Test
  void selectIssueCountDimensionsForBranches_whenBranchHasNoIssues_shouldReturnEmpty() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();

    assertThat(underTest.selectIssueCountDimensionsForBranches(db.getSession(), List.of(project.branchUuid()))).isEmpty();
    assertThat(underTest.selectIssueCountDimensionsForBranches(db.getSession(), List.of())).isEmpty();
  }

  @Test
  void selectIssueCountDimensionsByIds_shouldReturnMatchingDimensionsAndIgnoreMissingIds() {
    IssueCountDimensionKey bugKey = dimensionKey("MAIN", "MAJOR", "OPEN", "OPEN", RuleType.BUG, "java:S1234",
      Map.of("RELIABILITY", "HIGH"));
    IssueCountDimensionKey smellKey = dimensionKey("TEST", "MINOR", "FALSE_POSITIVE", "RESOLVED", RuleType.CODE_SMELL, "java:S5678",
      Map.of("MAINTAINABILITY", "LOW", "SECURITY", "MEDIUM"));
    IssueCountDimensionKey unselectedKey = dimensionKey("MAIN", "CRITICAL", "OPEN", "OPEN", RuleType.VULNERABILITY, "java:S9999",
      Map.of("SECURITY", "BLOCKER"));

    int bugDimId = insertIssueCountDimension(bugKey);
    int smellDimId = insertIssueCountDimension(smellKey);
    insertIssueCountDimension(unselectedKey);

    assertThat(underTest.selectIssueCountDimensionsByIds(db.getSession(), List.of())).isEmpty();
    assertThat(underTest.selectIssueCountDimensionsByIds(db.getSession(), List.of(bugDimId, smellDimId, -1)))
      .extracting(IssueCountDimension::id, IssueCountDimension::key)
      .containsExactlyInAnyOrder(
        tuple(bugDimId, bugKey),
        tuple(smellDimId, smellKey));
  }

  @Test
  void scrollIndexationIssues_shouldReturnDto() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("java").setLanguage("java")
      .replaceAllDefaultImpacts(List.of(new ImpactDto()
        .setSoftwareQuality(MAINTAINABILITY)
        .setSeverity(MEDIUM),
        new ImpactDto()
          .setSoftwareQuality(RELIABILITY)
          .setSeverity(LOW))));

    ComponentDto branchA = db.components().insertProjectBranch(project, b -> b.setKey("branchA"));
    ComponentDto fileA = db.components().insertComponent(newFileDto(branchA));

    IntStream.range(0, 100).forEach(i -> insertBranchIssueWithManualSeverity(branchA, fileA, rule, "A" + i, STATUS_OPEN, 1_340_000_000_000L));

    Cursor<IndexedIssueDto> issues = underTest.scrollIssuesForIndexation(db.getSession(), null, null);

    Iterator<IndexedIssueDto> iterator = issues.iterator();
    int issueCount = 0;
    while (iterator.hasNext()) {
      IndexedIssueDto next = iterator.next();
      assertThat(next.getRuleDefaultImpacts()).hasSize(2)
        .extracting(ImpactDto::getSoftwareQuality, ImpactDto::getSeverity, ImpactDto::isManualSeverity)
        .containsExactlyInAnyOrder(
          tuple(RELIABILITY, LOW, false),
          tuple(MAINTAINABILITY, MEDIUM, false));
      assertThat(next.getImpacts())
        .extracting(ImpactDto::getSoftwareQuality, ImpactDto::getSeverity, ImpactDto::isManualSeverity)
        .containsExactlyInAnyOrder(
          tuple(MAINTAINABILITY, HIGH, true),
          tuple(RELIABILITY, LOW, false));
      issueCount++;
    }
    assertThat(issueCount).isEqualTo(100);
  }

  @Test
  void selectHotspotsForMigration_returnsHotspotFindingsWithRuleTargetType_scopedByProject() {
    ProjectData projectA = db.components().insertPrivateProject();
    ComponentDto branchA = projectA.getMainBranchComponent();
    ComponentDto fileA = db.components().insertComponent(newFileDto(branchA));
    ProjectData projectB = db.components().insertPrivateProject();
    ComponentDto branchB = projectB.getMainBranchComponent();
    ComponentDto fileB = db.components().insertComponent(newFileDto(branchB));

    // Phase-1-converted rules (rule type already changed) and a rule not yet converted (still a hotspot).
    RuleDto vulnerabilityRule = db.rules().insert(r -> r.setType(RuleType.VULNERABILITY));
    RuleDto codeSmellRule = db.rules().insert(r -> r.setType(RuleType.CODE_SMELL));
    RuleDto stillHotspotRule = db.rules().insertHotspotRule();

    // Hotspot-typed findings (issue_type = SECURITY_HOTSPOT) — the migration input.
    IssueDto onVuln = db.issues().insert(vulnerabilityRule, branchA, fileA, i -> i.setType(RuleType.SECURITY_HOTSPOT));
    IssueDto onCodeSmell = db.issues().insert(codeSmellRule, branchA, fileA, i -> i.setType(RuleType.SECURITY_HOTSPOT));
    // Rule still a hotspot -> no target type -> never migratable, so not returned.
    IssueDto onStillHotspot = db.issues().insert(stillHotspotRule, branchB, fileB, i -> i.setType(RuleType.SECURITY_HOTSPOT));
    // Not a hotspot finding -> excluded.
    db.issues().insert(vulnerabilityRule, branchA, fileA, i -> i.setType(RuleType.VULNERABILITY));

    // All projects: only the findings whose rule was already converted.
    List<HotspotMigrationKeyDto> allKeys = underTest.selectHotspotKeysForMigration(db.getSession(), null, null, null, 100);
    assertThat(allKeys).extracting(HotspotMigrationKeyDto::getKee)
      .containsExactlyInAnyOrder(onVuln.getKey(), onCodeSmell.getKey())
      .doesNotContain(onStillHotspot.getKey());

    // Loading by keys is unchanged and still carries each finding's rule current type, including a still-hotspot
    // rule, so the migrator's guard can act on a rule that changed type after the key query ran.
    List<HotspotToMigrateDto> loaded = underTest.selectHotspotsForMigrationByKeys(db.getSession(),
      List.of(onVuln.getKey(), onCodeSmell.getKey(), onStillHotspot.getKey()));
    assertThat(loaded).extracting(HotspotToMigrateDto::getKey, HotspotToMigrateDto::getRuleTypeEnum)
      .containsExactlyInAnyOrder(
        tuple(onVuln.getKey(), RuleType.VULNERABILITY),
        tuple(onCodeSmell.getKey(), RuleType.CODE_SMELL),
        tuple(onStillHotspot.getKey(), RuleType.SECURITY_HOTSPOT));

    // Scoped to projectA (entity uuid): only its hotspot findings.
    List<HotspotMigrationKeyDto> scoped = underTest.selectHotspotKeysForMigration(db.getSession(),
      Set.of(projectA.getProjectDto().getUuid()), null, null, 100);
    assertThat(scoped).extracting(HotspotMigrationKeyDto::getKee)
      .containsExactlyInAnyOrder(onVuln.getKey(), onCodeSmell.getKey());

    // Scoping projectB, whose only hotspot finding is not migratable, yields nothing rather than falling back to
    // "all projects".
    assertThat(underTest.selectHotspotKeysForMigration(db.getSession(),
      Set.of(projectB.getProjectDto().getUuid()), null, null, 100)).isEmpty();
  }

  @Test
  void hotspotsForMigration_countsAgreeWithTheKeysThatWillBeMigrated() {
    ProjectData project = db.components().insertPrivateProject();
    ComponentDto branch = project.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(branch));
    RuleDto vulnerabilityRule = db.rules().insert(r -> r.setType(RuleType.VULNERABILITY));
    RuleDto stillHotspotRule = db.rules().insertHotspotRule();

    db.issues().insert(vulnerabilityRule, branch, file, i -> i.setType(RuleType.SECURITY_HOTSPOT));
    db.issues().insert(vulnerabilityRule, branch, file, i -> i.setType(RuleType.SECURITY_HOTSPOT));
    db.issues().insert(stillHotspotRule, branch, file, i -> i.setType(RuleType.SECURITY_HOTSPOT));

    // The remaining count must match what the key query returns, otherwise migration_status could never reach zero.
    assertThat(underTest.countHotspotsForMigration(db.getSession(), null)).isEqualTo(2);
    assertThat(underTest.selectHotspotKeysForMigration(db.getSession(), null, null, null, 100)).hasSize(2);
    // The excluded findings stay visible through the dedicated count.
    assertThat(underTest.countNotConvertedHotspotsForMigration(db.getSession(), null)).isEqualTo(1);

    Set<String> scope = Set.of(project.getProjectDto().getUuid());
    assertThat(underTest.countHotspotsForMigration(db.getSession(), scope)).isEqualTo(2);
    assertThat(underTest.countNotConvertedHotspotsForMigration(db.getSession(), scope)).isEqualTo(1);
  }

  @Test
  void hotspotsForMigration_excludeFindingsWhoseBranchRowIsGone() {
    ProjectData project = db.components().insertPrivateProject();
    ComponentDto branch = project.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(branch));
    RuleDto vulnerabilityRule = db.rules().insert(r -> r.setType(RuleType.VULNERABILITY));
    IssueDto kept = db.issues().insert(vulnerabilityRule, branch, file, i -> i.setType(RuleType.SECURITY_HOTSPOT));
    IssueDto orphan = db.issues().insert(vulnerabilityRule, branch, file, i -> i.setType(RuleType.SECURITY_HOTSPOT));

    // Point one finding at a branch uuid that has no project_branches row. Such rows exist on real instances and
    // cannot be migrated (the by-keys load inner-joins components on project_uuid), so they must not be returned
    // or counted - otherwise the remaining count would never reach zero.
    db.executeUpdateSql("update issues set project_uuid = 'missing-branch-uuid' where kee = '" + orphan.getKey() + "'");

    assertThat(underTest.selectHotspotKeysForMigration(db.getSession(), null, null, null, 100))
      .extracting(HotspotMigrationKeyDto::getKee)
      .containsExactly(kept.getKey());
    assertThat(underTest.countHotspotsForMigration(db.getSession(), null)).isEqualTo(1);
    assertThat(underTest.countNotConvertedHotspotsForMigration(db.getSession(), null)).isZero();
  }

  @Test
  void hotspotsForMigration_rejectAnEmptyScopeInsteadOfScanningEverything() {
    Set<String> emptyScope = Set.of();
    DbSession session = db.getSession();

    assertThatThrownBy(() -> underTest.selectHotspotKeysForMigration(session, emptyScope, null, null, 100))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("must be null (all projects) or non-empty");
    assertThatThrownBy(() -> underTest.countHotspotsForMigration(session, emptyScope))
      .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> underTest.countNotConvertedHotspotsForMigration(session, emptyScope))
      .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void selectHotspotKeysForMigration_paginatesByKeysetWithoutGapsOrDuplicates() {
    ProjectData project = db.components().insertPrivateProject();
    ComponentDto branch = project.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(branch));
    RuleDto vulnerabilityRule = db.rules().insert(r -> r.setType(RuleType.VULNERABILITY));
    IssueDto h1 = db.issues().insert(vulnerabilityRule, branch, file, i -> i.setType(RuleType.SECURITY_HOTSPOT));
    IssueDto h2 = db.issues().insert(vulnerabilityRule, branch, file, i -> i.setType(RuleType.SECURITY_HOTSPOT));
    IssueDto h3 = db.issues().insert(vulnerabilityRule, branch, file, i -> i.setType(RuleType.SECURITY_HOTSPOT));

    List<String> collected = new ArrayList<>();
    String lastBranchUuid = null;
    String lastKee = null;
    while (true) {
      List<HotspotMigrationKeyDto> page = underTest.selectHotspotKeysForMigration(db.getSession(), null, lastBranchUuid, lastKee, 2);
      if (page.isEmpty()) {
        break;
      }
      page.forEach(row -> collected.add(row.getKee()));
      HotspotMigrationKeyDto last = page.get(page.size() - 1);
      lastBranchUuid = last.getBranchUuid();
      lastKee = last.getKee();
      if (page.size() < 2) {
        break;
      }
    }
    assertThat(collected)
      .containsExactlyInAnyOrder(h1.getKey(), h2.getKey(), h3.getKey())
      .doesNotHaveDuplicates();
  }

  @Test
  void selectRepairKeysForMigration_returnsOnlyClosedFormerHotspotRowsThatNeedRepair() {
    ProjectData project = db.components().insertPrivateProject();
    ComponentDto branch = project.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(branch));
    RuleDto rule = db.rules().insert(r -> r.setType(RuleType.VULNERABILITY));
    String tag = "former-hotspot";

    // Reviewed/Safe stored as CLOSED + WONTFIX by the previous mapping.
    IssueDto safe = insertMigratedRow(rule, branch, file, "CLOSED", "WONTFIX", tag, false);
    // Reviewed/Fixed stored as CLOSED + FIXED: only returned with the migration's status diff REVIEWED -> CLOSED.
    IssueDto fixedWithDiff = insertMigratedRow(rule, branch, file, "CLOSED", "FIXED", tag, true);
    // A hotspot that was already closed before the migration looks the same, minus that diff.
    insertMigratedRow(rule, branch, file, "CLOSED", "FIXED", tag, false);
    insertMigratedRow(rule, branch, file, "CLOSED", "REMOVED", tag, true);
    insertMigratedRow(rule, branch, file, "CLOSED", "FALSE-POSITIVE", tag, true);
    // A Reviewed hotspot the analyzer closed (code fixed) carries REVIEWED -> CLOSED too, but in its own entry, with no
    // tags change: only the migration's entry, which also tags the row, identifies a broken Fixed row.
    IssueDto closedByAnalyzer = insertMigratedRow(rule, branch, file, "CLOSED", "FIXED", tag, false);
    db.issues().insertFieldDiffs(closedByAnalyzer, new FieldDiffs()
      .setIssueKey(closedByAnalyzer.getKey())
      .setCreationDate(new Date())
      .setDiff("status", "REVIEWED", "CLOSED")
      .setDiff("resolution", "", "FIXED"));
    // Not a closed row, not tagged, or not a former hotspot at all.
    insertMigratedRow(rule, branch, file, "OPEN", null, tag, false);
    insertMigratedRow(rule, branch, file, "RESOLVED", "WONTFIX", tag, false);
    insertMigratedRow(rule, branch, file, "RESOLVED", "FIXED", tag, true);
    insertMigratedRow(rule, branch, file, "CLOSED", "WONTFIX", "other", false);
    // The tag filter is a coarse substring pre-filter: a look-alike is returned, and the migrator re-checks the exact tag.
    IssueDto lookAlike = insertMigratedRow(rule, branch, file, "CLOSED", "WONTFIX", "former-hotspot-x", false);
    // issue_type 4 is the hotspot migration's own input, never a repair candidate.
    db.issues().insert(rule, branch, file, i -> i.setType(RuleType.SECURITY_HOTSPOT).setStatus("CLOSED").setResolution("WONTFIX").setTags(List.of(tag)));

    assertThat(underTest.selectRepairKeysForMigration(db.getSession(), null))
      .extracting(HotspotMigrationKeyDto::getKee)
      .containsExactlyInAnyOrder(safe.getKey(), fixedWithDiff.getKey(), lookAlike.getKey());
  }

  /**
   * A row repaired once records CLOSED -> RESOLVED. If a later analysis closes it again, the migration's old entry
   * (REVIEWED -> CLOSED with the tags change) must not select it a second time.
   */
  @Test
  void selectRepairKeysForMigration_doesNotSelectARowThatWasAlreadyRepairedAndClosedAgain() {
    ProjectData project = db.components().insertPrivateProject();
    ComponentDto branch = project.getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(branch));
    RuleDto rule = db.rules().insert(r -> r.setType(RuleType.VULNERABILITY));
    String tag = "former-hotspot";
    IssueDto notYetRepaired = insertMigratedRow(rule, branch, file, "CLOSED", "FIXED", tag, true);
    IssueDto repairedThenClosed = insertMigratedRow(rule, branch, file, "CLOSED", "FIXED", tag, true);
    db.issues().insertFieldDiffs(repairedThenClosed, new FieldDiffs()
      .setIssueKey(repairedThenClosed.getKey())
      .setCreationDate(new Date())
      .setDiff("status", "CLOSED", "RESOLVED")
      .setDiff("resolution", "FIXED", "WONTFIX"));
    db.issues().insertFieldDiffs(repairedThenClosed, new FieldDiffs()
      .setIssueKey(repairedThenClosed.getKey())
      .setCreationDate(new Date())
      .setDiff("status", "RESOLVED", "CLOSED")
      .setDiff("resolution", "WONTFIX", "FIXED"));

    assertThat(underTest.selectRepairKeysForMigration(db.getSession(), null))
      .extracting(HotspotMigrationKeyDto::getKee)
      .containsExactly(notYetRepaired.getKey());
  }

  @Test
  void selectRepairKeysForMigration_isScopedByProject() {
    ProjectData projectA = db.components().insertPrivateProject();
    ComponentDto branchA = projectA.getMainBranchComponent();
    ProjectData projectB = db.components().insertPrivateProject();
    ComponentDto branchB = projectB.getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setType(RuleType.CODE_SMELL));
    IssueDto inA = insertMigratedRow(rule, branchA, db.components().insertComponent(newFileDto(branchA)), "CLOSED", "WONTFIX", "former-hotspot", false);
    IssueDto inB = insertMigratedRow(rule, branchB, db.components().insertComponent(newFileDto(branchB)), "CLOSED", "WONTFIX", "former-hotspot", false);

    assertThat(underTest.selectRepairKeysForMigration(db.getSession(), null))
      .extracting(HotspotMigrationKeyDto::getKee)
      .containsExactlyInAnyOrder(inA.getKey(), inB.getKey());
    assertThat(underTest.selectRepairKeysForMigration(db.getSession(), Set.of(projectA.projectUuid())))
      .extracting(HotspotMigrationKeyDto::getKee)
      .containsExactly(inA.getKey());
    assertThat(underTest.selectRepairKeysForMigration(db.getSession(), Set.of(projectB.projectUuid())))
      .extracting(HotspotMigrationKeyDto::getKee)
      .containsExactly(inB.getKey());
  }

  @Test
  void selectRepairKeysForMigration_rejectsAnEmptyScopeInsteadOfScanningEverything() {
    Set<String> emptyScope = Set.of();
    DbSession session = db.getSession();

    assertThatThrownBy(() -> underTest.selectRepairKeysForMigration(session, emptyScope))
      .isInstanceOf(IllegalArgumentException.class)
      .hasMessageContaining("must be null (all projects) or non-empty");
  }

  @Test
  void selectRepairKeysForMigration_returnsEveryRowOnceOrderedByBranchThenKey() {
    ProjectData project = db.components().insertPrivateProject();
    ComponentDto mainBranch = project.getMainBranchComponent();
    ComponentDto featureBranch = db.components().insertProjectBranch(mainBranch);
    RuleDto rule = db.rules().insert(r -> r.setType(RuleType.BUG));
    List<IssueDto> rows = new ArrayList<>();
    for (ComponentDto branch : List.of(mainBranch, featureBranch)) {
      ComponentDto file = db.components().insertComponent(newFileDto(branch));
      for (int i = 0; i < 3; i++) {
        rows.add(insertMigratedRow(rule, branch, file, "CLOSED", i % 2 == 0 ? "WONTFIX" : "FIXED", "former-hotspot", i % 2 != 0));
      }
    }

    List<HotspotMigrationKeyDto> keys = underTest.selectRepairKeysForMigration(db.getSession(), null);

    assertThat(keys).extracting(HotspotMigrationKeyDto::getKee).containsExactlyInAnyOrderElementsOf(rows.stream().map(IssueDto::getKey).toList());
    assertThat(keys).isSortedAccordingTo(java.util.Comparator.comparing(HotspotMigrationKeyDto::getBranchUuid).thenComparing(HotspotMigrationKeyDto::getKee));
  }

  @Test
  void selectRepairKeysForMigration_rowsLeaveTheSelectionOnceRepaired() {
    ProjectData project = db.components().insertPrivateProject();
    ComponentDto branch = project.getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setType(RuleType.VULNERABILITY));
    IssueDto row = insertMigratedRow(rule, branch, db.components().insertComponent(newFileDto(branch)), "CLOSED", "WONTFIX", "former-hotspot", false);
    assertThat(underTest.selectRepairKeysForMigration(db.getSession(), null)).hasSize(1);

    db.executeUpdateSql("update issues set status = 'RESOLVED' where kee = '" + row.getKey() + "'");

    assertThat(underTest.selectRepairKeysForMigration(db.getSession(), null)).isEmpty();
  }

  @Test
  void selectIssueKeysByComponentUuid() {
    // contains I1 and I2
    prepareTables();

    Set<String> issues = underTest.selectIssueKeysByComponentUuid(db.getSession(), PROJECT_UUID);

    // results are not ordered, so do not use "containsExactly"
    assertThat(issues).containsOnly("I1", "I2");
  }

  @Test
  void selectIssueKeysByComponentUuidFiltersAccordingly() {
    // contains I1 and I2
    prepareTables();

    // adds I3
    underTest.insert(db.getSession(), newIssueDto("I3")
      .setMessage("the message")
      .setRuleUuid(RULE.getUuid())
      .setComponentUuid(FILE_UUID)
      .setStatus("OPEN")
      .setProjectUuid(PROJECT_UUID));

    // Filter by including repositories
    Set<String> issues = underTest.selectIssueKeysByComponentUuid(db.getSession(), PROJECT_UUID, List.of("xoo"),
      emptyList(), emptyList(), 1);
    // results are not ordered, so do not use "containsExactly"
    assertThat(issues).containsOnly("I1", "I3");

    // Filter by excluding repositories
    issues = underTest.selectIssueKeysByComponentUuid(db.getSession(), PROJECT_UUID, emptyList(), List.of("xoo"),
      emptyList(), 1);
    assertThat(issues).isEmpty();

    // Filter by language
    issues = underTest.selectIssueKeysByComponentUuid(db.getSession(), PROJECT_UUID, emptyList(), emptyList(), List.of("xoo"), 1);
    assertThat(issues).containsOnly("I1", "I3");
  }

  @Test
  void selectIssueKeysByComponentUuidAndChangedSinceFiltersAccordingly() {
    long t1 = 1_340_000_000_000L;
    long t2 = 1_400_000_000_000L;
    // contains I1 and I2
    prepareTables();
    // Insert I3, I4, where t1 < t2
    IntStream.range(3, 5).forEach(i -> underTest.insert(db.getSession(), newIssueDto("I" + i).setUpdatedAt(t1)));

    // Filter by including repositories
    Set<String> issues = underTest.selectIssueKeysByComponentUuidAndChangedSinceDate(db.getSession(), PROJECT_UUID, t2, List.of("xoo"),
      emptyList(), emptyList(), 1);
    // results are not ordered, so do not use "containsExactly"
    assertThat(issues).contains("I1");

    // Filter by excluding repositories
    issues = underTest.selectIssueKeysByComponentUuidAndChangedSinceDate(db.getSession(), PROJECT_UUID, t2,
      emptyList(), List.of("xoo"), emptyList(), 1);
    assertThat(issues).isEmpty();

    // Filter by language
    issues = underTest.selectIssueKeysByComponentUuidAndChangedSinceDate(db.getSession(), PROJECT_UUID, t2, emptyList(),
      emptyList(), List.of("xoo"), 1);
    assertThat(issues).contains("I1");
  }

  @Test
  void selectByBranch() {
    long updatedAt = 1_340_000_000_000L;
    long changedSince = 1_000_000_000_000L;

    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("java").setLanguage("java").setType(RuleType.VULNERABILITY));

    ComponentDto branchA = db.components().insertProjectBranch(project, b -> b.setKey("branchA"));
    ComponentDto fileA = db.components().insertComponent(newFileDto(branchA));

    List<String> statusesA = List.of(STATUS_OPEN, STATUS_REVIEWED, STATUS_CLOSED, STATUS_RESOLVED);
    IntStream.range(0, statusesA.size()).forEach(i -> insertBranchIssue(branchA, fileA, rule, "A" + i, statusesA.get(i), updatedAt));

    insertBranchIssue(branchA, fileA, rule, "WithResolution", STATUS_RESOLVED, RESOLUTION_FIXED, updatedAt);

    ComponentDto branchB = db.components().insertProjectBranch(project, b -> b.setKey("branchB"));
    ComponentDto fileB = db.components().insertComponent(newFileDto(branchB));

    List<String> statusesB = List.of(STATUS_OPEN, STATUS_RESOLVED);
    IntStream.range(0, statusesB.size()).forEach(i -> insertBranchIssue(branchB, fileB, rule, "B" + i, statusesB.get(i), updatedAt));

    List<IssueDto> branchAIssuesA1 = underTest.selectByBranch(db.getSession(), Set.of("issueA0", "issueA1", "issueA3",
      "issueWithResolution"),
      buildSelectByBranchQuery(branchA, false, changedSince));

    assertThat(branchAIssuesA1)
      .extracting(IssueDto::getKey, IssueDto::getStatus, IssueDto::getResolution)
      .containsExactlyInAnyOrder(
        tuple("issueA0", STATUS_OPEN, null),
        tuple("issueA1", STATUS_REVIEWED, null),
        tuple("issueA3", STATUS_RESOLVED, null),
        tuple("issueWithResolution", STATUS_RESOLVED, RESOLUTION_FIXED));

    assertThat(branchAIssuesA1.get(0))
      .extracting(IssueDto::getMessage, IssueDto::parseMessageFormattings)
      .containsOnly("message", MESSAGE_FORMATTING);

    List<IssueDto> branchAIssuesA2 = underTest.selectByBranch(db.getSession(), Set.of("issueA0", "issueA1", "issueA3"),
      buildSelectByBranchQuery(branchA, true, changedSince));

    assertThat(branchAIssuesA2)
      .extracting(IssueDto::getKey, IssueDto::getStatus)
      .containsExactlyInAnyOrder(tuple("issueA0", STATUS_OPEN),
        tuple("issueA1", STATUS_REVIEWED),
        tuple("issueA3", STATUS_RESOLVED));

    List<IssueDto> branchBIssuesB1 = underTest.selectByBranch(db.getSession(), Set.of("issueB0", "issueB1"),
      buildSelectByBranchQuery(branchB, false, changedSince));

    assertThat(branchBIssuesB1)
      .extracting(IssueDto::getKey, IssueDto::getStatus)
      .containsExactlyInAnyOrder(
        tuple("issueB0", STATUS_OPEN),
        tuple("issueB1", STATUS_RESOLVED));

    List<IssueDto> branchBIssuesB2 = underTest.selectByBranch(db.getSession(), Set.of("issueB0", "issueB1"),
      buildSelectByBranchQuery(branchB, true, changedSince));

    assertThat(branchBIssuesB2)
      .extracting(IssueDto::getKey, IssueDto::getStatus)
      .containsExactlyInAnyOrder(tuple("issueB0", STATUS_OPEN),
        tuple("issueB1", STATUS_RESOLVED));
  }

  @Test
  void selectByBranch_shouldReturnProducer() {
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    RuleDto rule = db.rules().insert(r -> r.setRepositoryKey("java").setLanguage("java").setType(RuleType.VULNERABILITY));
    ComponentDto branch = db.components().insertProjectBranch(project, b -> b.setKey("branchProducer"));
    ComponentDto file = db.components().insertComponent(newFileDto(branch));

    db.issues().insert(rule, branch, file, i -> i.setKee("issueScanner")
      .setStatus(STATUS_OPEN)
      .setType(rule.getType()));
    db.issues().insert(rule, branch, file, i -> i.setKee("issueHunterAgent")
      .setStatus(STATUS_OPEN)
      .setType(rule.getType())
      .setIssueProducer(IssueProducer.HUNTER_AGENT));

    List<IssueDto> result = underTest.selectByBranch(db.getSession(), Set.of("issueScanner", "issueHunterAgent"),
      buildSelectByBranchQuery(branch, false, 1_000_000_000_000L));

    assertThat(result)
      .extracting(IssueDto::getKey, IssueDto::getIssueProducer)
      .containsExactlyInAnyOrder(
        tuple("issueScanner", IssueProducer.SCANNER),
        tuple("issueHunterAgent", IssueProducer.HUNTER_AGENT));
  }

  @Test
  void selectOpenByComponentUuid() {
    RuleDto rule = db.rules().insert();
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto projectBranch = db.components().insertProjectBranch(project,
      b -> b.setKey("feature/foo")
        .setBranchType(BranchType.BRANCH));

    ComponentDto file = db.components().insertComponent(newFileDto(projectBranch));

    IssueDto openIssue = db.issues().insert(rule, projectBranch, file, i -> i.setStatus(STATUS_OPEN).setResolution(null));
    db.issues().insert(rule, projectBranch, file, i -> i.setStatus(STATUS_CLOSED).setResolution(RESOLUTION_FIXED));
    IssueDto reopenedIssue = db.issues().insert(rule, projectBranch, file, i -> i.setStatus(STATUS_REOPENED).setResolution(null));
    IssueDto confirmedIssue = db.issues().insert(rule, projectBranch, file, i -> i.setStatus(STATUS_CONFIRMED).setResolution(null));
    IssueDto wontfixIssue = db.issues().insert(rule, projectBranch, file,
      i -> i.setStatus(STATUS_RESOLVED).setResolution(RESOLUTION_WONT_FIX));
    IssueDto fpIssue = db.issues().insert(rule, projectBranch, file,
      i -> i.setStatus(STATUS_RESOLVED).setResolution(RESOLUTION_FALSE_POSITIVE));

    assertThat(underTest.selectOpenScannerIssuesByComponentUuids(db.getSession(), Collections.singletonList(file.uuid())))
      .extracting("kee")
      .containsOnly(openIssue.getKey(), reopenedIssue.getKey(), confirmedIssue.getKey(), wontfixIssue.getKey(), fpIssue.getKey());
  }

  @Test
  void selectOpenScannerIssuesByComponentUuids_excludes_hunter_agent_issues() {
    RuleDto rule = db.rules().insert();
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto projectBranch = db.components().insertProjectBranch(project,
      b -> b.setKey("feature/foo")
        .setBranchType(BranchType.BRANCH));

    ComponentDto file = db.components().insertComponent(newFileDto(projectBranch));

    IssueDto scannerIssue = db.issues().insert(rule, projectBranch, file,
      i -> i.setStatus(STATUS_OPEN).setResolution(null).setIssueProducer(IssueProducer.SCANNER));
    db.issues().insert(rule, projectBranch, file,
      i -> i.setStatus(STATUS_OPEN).setResolution(null).setIssueProducer(IssueProducer.HUNTER_AGENT));

    assertThat(underTest.selectOpenScannerIssuesByComponentUuids(db.getSession(), Collections.singletonList(file.uuid())))
      .extracting("kee")
      .containsOnly(scannerIssue.getKey());
  }

  @Test
  void selectNonClosedHunterAgentIssuesByBranchUuid_returns_only_open_hunterAgent_issues_for_the_branch() {
    RuleDto rule = db.rules().insert();
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto branch = db.components().insertProjectBranch(project, b -> b.setKey("feature/foo").setBranchType(BranchType.BRANCH));
    ComponentDto file = db.components().insertComponent(newFileDto(branch));

    IssueDto openHunterAgentIssue = db.issues().insert(rule, branch, file,
      i -> i.setStatus(STATUS_OPEN).setResolution(null).setIssueProducer(IssueProducer.HUNTER_AGENT));
    db.issues().insert(rule, branch, file, i -> i.setStatus(STATUS_OPEN).setResolution(null).setIssueProducer(IssueProducer.SCANNER));
    db.issues().insert(rule, branch, file,
      i -> i.setStatus(STATUS_CLOSED).setResolution(RESOLUTION_FIXED).setIssueProducer(IssueProducer.HUNTER_AGENT));

    ComponentDto otherProject = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto otherBranch = db.components().insertProjectBranch(otherProject, b -> b.setKey("feature/bar").setBranchType(BranchType.BRANCH));
    ComponentDto otherFile = db.components().insertComponent(newFileDto(otherBranch));
    db.issues().insert(rule, otherBranch, otherFile,
      i -> i.setStatus(STATUS_OPEN).setResolution(null).setIssueProducer(IssueProducer.HUNTER_AGENT));

    List<IssueWithoutRuleInfoDto> result = underTest.selectNonClosedHunterAgentIssuesByBranchUuid(db.getSession(), branch.uuid());

    assertThat(result).extracting(IssueWithoutRuleInfoDto::getKey).containsExactly(openHunterAgentIssue.getKey());
    assertThat(result.get(0).getRuleUuid()).isEqualTo(rule.getUuid());
  }

  @Test
  void selectClosedHunterAgentIssuesByKeys_returns_only_closed_hunterAgent_issues_matching_keys() {
    RuleDto rule = db.rules().insert();
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto branch = db.components().insertProjectBranch(project, b -> b.setKey("feature/foo").setBranchType(BranchType.BRANCH));
    ComponentDto file = db.components().insertComponent(newFileDto(branch));

    IssueDto closedRequested = db.issues().insert(rule, branch, file,
      i -> i.setStatus(STATUS_CLOSED).setResolution(RESOLUTION_FIXED).setIssueProducer(IssueProducer.HUNTER_AGENT));
    db.issues().insert(rule, branch, file,
      i -> i.setStatus(STATUS_CLOSED).setResolution(RESOLUTION_FIXED).setIssueProducer(IssueProducer.HUNTER_AGENT));
    db.issues().insert(rule, branch, file, i -> i.setStatus(STATUS_OPEN).setResolution(null).setIssueProducer(IssueProducer.HUNTER_AGENT));
    IssueDto closedScannerIssue = db.issues().insert(rule, branch, file,
      i -> i.setStatus(STATUS_CLOSED).setResolution(RESOLUTION_FIXED).setIssueProducer(IssueProducer.SCANNER));

    ComponentDto otherProject = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto otherBranch = db.components().insertProjectBranch(otherProject, b -> b.setKey("feature/bar").setBranchType(BranchType.BRANCH));
    ComponentDto otherFile = db.components().insertComponent(newFileDto(otherBranch));
    IssueDto closedOnOtherBranch = db.issues().insert(rule, otherBranch, otherFile,
      i -> i.setStatus(STATUS_CLOSED).setResolution(RESOLUTION_FIXED).setIssueProducer(IssueProducer.HUNTER_AGENT));

    List<IssueWithoutRuleInfoDto> result = underTest.selectClosedHunterAgentIssuesByKeys(db.getSession(), branch.uuid(),
      Set.of(closedRequested.getKey(), closedScannerIssue.getKey(), closedOnOtherBranch.getKey(), "unknown-key"));

    assertThat(result).extracting(IssueWithoutRuleInfoDto::getKey).containsExactly(closedRequested.getKey());
  }

  @Test
  void selectClosedHunterAgentIssuesByKeys_returns_emptyList_forEmptyKeyCollection() {
    assertThat(underTest.selectClosedHunterAgentIssuesByKeys(db.getSession(), "branch-uuid", Set.of())).isEmpty();
  }

  @Test
  void selectOpenByComponentUuid_should_correctly_map_required_fields() {
    RuleDto rule = db.rules().insert();
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto projectBranch = db.components().insertProjectBranch(project,
      b -> b.setKey("feature/foo")
        .setBranchType(BranchType.BRANCH));

    ComponentDto file = db.components().insertComponent(newFileDto(projectBranch));
    IssueDto fpIssue = db.issues().insert(rule, projectBranch, file, i -> i.setStatus("RESOLVED").setResolution("FALSE-POSITIVE"));

    PrIssueDto fp = underTest.selectOpenScannerIssuesByComponentUuids(db.getSession(), Collections.singletonList(file.uuid())).get(0);
    assertThat(fp.getLine()).isEqualTo(fpIssue.getLine());
    assertThat(fp.getMessage()).isEqualTo(fpIssue.getMessage());
    assertThat(fp.getChecksum()).isEqualTo(fpIssue.getChecksum());
    assertThat(fp.getRuleKey()).isEqualTo(fpIssue.getRuleKey());
    assertThat(fp.getStatus()).isEqualTo(fpIssue.getStatus());

    assertThat(fp.getLine()).isNotNull();
    assertThat(fp.getLine()).isNotZero();
    assertThat(fp.getMessage()).isNotNull();
    assertThat(fp.getChecksum()).isNotNull();
    assertThat(fp.getChecksum()).isNotEmpty();
    assertThat(fp.getRuleKey()).isNotNull();
    assertThat(fp.getStatus()).isNotNull();
    assertThat(fp.getBranchKey()).isEqualTo("feature/foo");
    assertThat(fp.getIssueUpdateDate()).isNotNull();
  }

  @Test
  void test_selectIssueGroupsByComponent_on_component_without_issues() {
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));

    Collection<IssueGroupDto> groups = underTest.selectIssueGroupsByComponent(db.getSession(), file, 1_000L);

    assertThat(groups).isEmpty();
  }

  @Test
  void selectByKey_givenOneIssueWithQuickFix_selectOneIssueWithQuickFix() {
    underTest.insert(db.getSession(), newIssueDto(ISSUE_KEY1)
      .setMessage("the message")
      .setRuleUuid(RULE.getUuid())
      .setComponentUuid(FILE_UUID)
      .setProjectUuid(PROJECT_UUID)
      .setQuickFixAvailable(true));

    IssueDto issue = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);

    assertThat(issue.getKee()).isEqualTo(ISSUE_KEY1);
    assertThat(issue.isQuickFixAvailable()).isTrue();
  }

  @Test
  void selectByKey_givenOneIssueWithoutQuickFix_selectOneIssueWithoutQuickFix() {
    underTest.insert(db.getSession(), createIssueWithKey(ISSUE_KEY1));

    IssueDto issue = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);

    assertThat(issue.getKee()).isEqualTo(ISSUE_KEY1);
    assertThat(issue.isQuickFixAvailable()).isFalse();
  }

  @Test
  void selectIssueGroupsByComponent_on_file() {
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));
    RuleDto rule = db.rules().insert();
    db.issues().insert(rule, project, file,
      i -> i.setStatus("RESOLVED").setResolution("FALSE-POSITIVE").setSeverity("MAJOR").setType(RuleType.BUG).setIssueCreationTime(1_500L));
    db.issues().insert(rule, project, file,
      i -> i.setStatus("OPEN").setResolution(null).setSeverity("CRITICAL").setType(RuleType.BUG).setIssueCreationTime(1_600L));
    IssueDto criticalBug2 = db.issues().insert(rule, project, file,
      i -> i.setStatus("OPEN").setResolution(null).setSeverity("CRITICAL").setType(RuleType.BUG).setIssueCreationTime(1_700L));
    // closed issues are ignored
    db.issues().insert(rule, project, file,
      i -> i.setStatus("CLOSED").setResolution("REMOVED").setSeverity("CRITICAL").setType(RuleType.BUG).setIssueCreationTime(1_700L));

    Collection<IssueGroupDto> result = underTest.selectIssueGroupsByComponent(db.getSession(), file, 1_000L);

    assertThat(result.stream().mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(3);

    assertThat(result.stream().filter(g -> g.getRuleType() == RuleType.BUG.getDbConstant()).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(3);
    assertThat(result.stream().filter(g -> g.getRuleType() == RuleType.CODE_SMELL.getDbConstant()).mapToLong(IssueGroupDto::getCount).sum()).isZero();
    assertThat(result.stream().filter(g -> g.getRuleType() == RuleType.VULNERABILITY.getDbConstant()).mapToLong(IssueGroupDto::getCount).sum()).isZero();

    assertThat(result.stream().filter(g -> g.getSeverity().equals("CRITICAL")).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(2);
    assertThat(result.stream().filter(g -> g.getSeverity().equals("MAJOR")).mapToLong(IssueGroupDto::getCount).sum()).isOne();
    assertThat(result.stream().filter(g -> g.getSeverity().equals("MINOR")).mapToLong(IssueGroupDto::getCount).sum()).isZero();

    assertThat(result.stream().filter(g -> g.getStatus().equals("OPEN")).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(2);
    assertThat(result.stream().filter(g -> g.getStatus().equals("RESOLVED")).mapToLong(IssueGroupDto::getCount).sum()).isOne();
    assertThat(result.stream().filter(g -> g.getStatus().equals("CLOSED")).mapToLong(IssueGroupDto::getCount).sum()).isZero();

    assertThat(result.stream().filter(g -> "FALSE-POSITIVE".equals(g.getResolution())).mapToLong(IssueGroupDto::getCount).sum()).isOne();
    assertThat(result.stream().filter(g -> g.getResolution() == null).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(2);

    assertThat(result.stream().filter(IssueGroupDto::isInLeak).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(3);
    assertThat(result.stream().filter(g -> !g.isInLeak()).mapToLong(IssueGroupDto::getCount).sum()).isZero();

    // test leak
    result = underTest.selectIssueGroupsByComponent(db.getSession(), file, 999_999_999L);
    assertThat(result.stream().filter(IssueGroupDto::isInLeak).mapToLong(IssueGroupDto::getCount).sum()).isZero();
    assertThat(result.stream().filter(g -> !g.isInLeak()).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(3);

    // test leak using exact creation time of criticalBug2 issue
    result = underTest.selectIssueGroupsByComponent(db.getSession(), file, criticalBug2.getIssueCreationTime());
    assertThat(result.stream().filter(IssueGroupDto::isInLeak).mapToLong(IssueGroupDto::getCount).sum()).isZero();
    assertThat(result.stream().filter(g -> !g.isInLeak()).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(3);
  }

  @Test
  void selectGroupsOfComponentTreeOnLeak_on_file_new_code_reference_branch() {
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));
    RuleDto rule = db.rules().insert();
    IssueDto fpBug = db.issues().insert(rule, project, file,
      i -> i.setStatus("RESOLVED").setResolution("FALSE-POSITIVE").setSeverity("MAJOR").setType(RuleType.BUG));
    IssueDto criticalBug1 = db.issues().insert(rule, project, file,
      i -> i.setStatus("OPEN").setResolution(null).setSeverity("CRITICAL").setType(RuleType.BUG));
    IssueDto criticalBug2 = db.issues().insert(rule, project, file,
      i -> i.setStatus("OPEN").setResolution(null).setSeverity("CRITICAL").setType(RuleType.BUG));

    db.issues().insert(rule, project, file,
      i -> i.setStatus("OPEN").setResolution(null).setSeverity("CRITICAL").setType(RuleType.BUG));

    // two issues part of new code period on reference branch
    db.issues().insertNewCodeReferenceIssue(fpBug);
    db.issues().insertNewCodeReferenceIssue(criticalBug1);
    db.issues().insertNewCodeReferenceIssue(criticalBug2);

    Collection<IssueGroupDto> result = underTest.selectIssueGroupsByComponent(db.getSession(), file, -1);

    assertThat(result.stream().mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(4);

    assertThat(result.stream().filter(g -> g.getRuleType() == RuleType.BUG.getDbConstant()).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(4);
    assertThat(result.stream().filter(g -> g.getRuleType() == RuleType.CODE_SMELL.getDbConstant()).mapToLong(IssueGroupDto::getCount).sum()).isZero();
    assertThat(result.stream().filter(g -> g.getRuleType() == RuleType.VULNERABILITY.getDbConstant()).mapToLong(IssueGroupDto::getCount).sum()).isZero();

    assertThat(result.stream().filter(g -> g.getSeverity().equals("CRITICAL")).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(3);
    assertThat(result.stream().filter(g -> g.getSeverity().equals("MAJOR")).mapToLong(IssueGroupDto::getCount).sum()).isOne();
    assertThat(result.stream().filter(g -> g.getSeverity().equals("MINOR")).mapToLong(IssueGroupDto::getCount).sum()).isZero();

    assertThat(result.stream().filter(g -> g.getStatus().equals("OPEN")).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(3);
    assertThat(result.stream().filter(g -> g.getStatus().equals("RESOLVED")).mapToLong(IssueGroupDto::getCount).sum()).isOne();
    assertThat(result.stream().filter(g -> g.getStatus().equals("CLOSED")).mapToLong(IssueGroupDto::getCount).sum()).isZero();

    assertThat(result.stream().filter(g -> "FALSE-POSITIVE".equals(g.getResolution())).mapToLong(IssueGroupDto::getCount).sum()).isOne();
    assertThat(result.stream().filter(g -> g.getResolution() == null).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(3);

    assertThat(result.stream().filter(IssueGroupDto::isInLeak).mapToLong(IssueGroupDto::getCount).sum()).isEqualTo(3);
    assertThat(result.stream().filter(g -> !g.isInLeak()).mapToLong(IssueGroupDto::getCount).sum()).isOne();
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void selectIssueImpactGroupsByComponent_shouldReturnImpactGroups(boolean inLeak) {

    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));
    RuleDto rule = db.rules().insert();
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_OPEN).setEffort(60L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH), createImpact(MAINTAINABILITY, LOW))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_OPEN).setEffort(60L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH), createImpact(MAINTAINABILITY, HIGH))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_REOPENED).setEffort(60L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_RESOLVED).setEffort(60L).setResolution(RESOLUTION_WONT_FIX).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));
    // issues in ignored status
    db.issues().insert(rule, project, file,
      i -> i.setStatus(Issue.STATUS_CLOSED).setEffort(60L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_RESOLVED).setEffort(60L).setResolution(RESOLUTION_FALSE_POSITIVE).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));

    Collection<IssueImpactGroupDto> result = underTest.selectIssueImpactGroupsByComponent(db.getSession(), file, inLeak ? 1L : Long.MAX_VALUE);

    assertThat(result).hasSize(5);
    assertThat(result.stream().filter(IssueImpactGroupDto::isInLeak)).hasSize(inLeak ? 5 : 0);
    assertThat(result.stream().mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(6);

    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == SECURITY).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(4);
    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == MAINTAINABILITY).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(2);

    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == SECURITY).mapToDouble(IssueImpactGroupDto::getEffort).sum()).isEqualTo(4 * 60);
    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == MAINTAINABILITY).mapToDouble(IssueImpactGroupDto::getEffort).sum()).isEqualTo(2 * 60);

    assertThat(result.stream().filter(g -> g.getSeverity() == HIGH).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(5);
    assertThat(result.stream().filter(g -> g.getSeverity() == LOW).mapToLong(IssueImpactGroupDto::getCount).sum()).isOne();

    assertThat(result.stream().filter(g -> STATUS_OPEN.equals(g.getStatus())).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(4);
    assertThat(result.stream().filter(g -> STATUS_REOPENED.equals(g.getStatus())).mapToLong(IssueImpactGroupDto::getCount).sum()).isOne();
    assertThat(result.stream().filter(g -> STATUS_RESOLVED.equals(g.getStatus())).mapToLong(IssueImpactGroupDto::getCount).sum()).isOne();

    assertThat(result.stream().filter(g -> RESOLUTION_WONT_FIX.equals(g.getResolution())).mapToLong(IssueImpactGroupDto::getCount).sum()).isOne();
    assertThat(result.stream().filter(g -> g.getResolution() == null).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(5);

    assertThat(result.stream().noneMatch(g -> STATUS_CLOSED.equals(g.getResolution()))).isTrue();
    assertThat(result.stream().noneMatch(g -> RESOLUTION_FALSE_POSITIVE.equals(g.getResolution()))).isTrue();
    assertThat(result.stream().noneMatch(g -> RELIABILITY == g.getSoftwareQuality())).isTrue();
    assertThat(result.stream().noneMatch(g -> MEDIUM == g.getSeverity())).isTrue();

  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void selectIssueImpactSeverityGroupsByComponent_shouldReturnImpactSeverityGroups(boolean inLeak) {

    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));
    RuleDto rule = db.rules().insert();
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_OPEN).setEffort(60L).replaceAllImpacts(List.of(createImpact(RELIABILITY, BLOCKER), createImpact(SECURITY,
        BLOCKER))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_OPEN).setEffort(60L).replaceAllImpacts(List.of(createImpact(RELIABILITY, BLOCKER))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_REOPENED).setEffort(60L).replaceAllImpacts(List.of(createImpact(RELIABILITY, INFO))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_REOPENED).setEffort(60L).replaceAllImpacts(List.of(createImpact(RELIABILITY, INFO), createImpact(SECURITY,
        BLOCKER))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_RESOLVED).setEffort(60L).setResolution(RESOLUTION_WONT_FIX)
        .replaceAllImpacts(List.of(createImpact(MAINTAINABILITY, HIGH), createImpact(RELIABILITY, INFO), createImpact(SECURITY, BLOCKER))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_RESOLVED).setEffort(60L).setResolution(RESOLUTION_WONT_FIX).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));
    // issues in ignored status
    db.issues().insert(rule, project, file,
      i -> i.setStatus(Issue.STATUS_CLOSED).setEffort(60L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_RESOLVED).setEffort(60L).setResolution(RESOLUTION_FALSE_POSITIVE).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));

    Collection<IssueImpactSeverityGroupDto> result = underTest.selectIssueImpactSeverityGroupsByComponent(db.getSession(), file, inLeak ? 1L : Long.MAX_VALUE);

    assertThat(result).hasSize(6);
    assertThat(result.stream().filter(IssueImpactSeverityGroupDto::isInLeak)).hasSize(inLeak ? 6 : 0);
    // 6 issues, but 1 has 2 different severity impact, and 1 has 3 different severity impact
    // The total count should then be 6 + 1 (1 additional severity for 1 issue) + 2 (2 additional severities from 1 issue)
    assertThat(result.stream().mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(6 + 1 + 2);

    assertThat(result.stream().filter(g -> g.getSeverity() == BLOCKER).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(4);
    assertThat(result.stream().filter(g -> g.getSeverity() == HIGH).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(2);
    assertThat(result.stream().filter(g -> g.getSeverity() == MEDIUM).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isZero();
    assertThat(result.stream().filter(g -> g.getSeverity() == LOW).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isZero();
    assertThat(result.stream().filter(g -> g.getSeverity() == INFO).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(3);

    assertThat(result.stream().filter(g -> RESOLUTION_WONT_FIX.equals(g.getResolution())).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(4);
    assertThat(result.stream().filter(g -> g.getResolution() == null).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(5);

    assertThat(result.stream().noneMatch(g -> STATUS_CLOSED.equals(g.getResolution()))).isTrue();
    assertThat(result.stream().noneMatch(g -> RESOLUTION_FALSE_POSITIVE.equals(g.getResolution()))).isTrue();
    assertThat(result.stream().noneMatch(g -> MEDIUM == g.getSeverity())).isTrue();

  }

  @Test
  void selectIssueImpactGroupsByComponent_whenNewCodeFromReferenceBranch_shouldReturnImpactGroups() {

    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));
    RuleDto rule = db.rules().insert();
    IssueDto issueInNewCodePeriod = db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_OPEN).setEffort(1L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH), createImpact(MAINTAINABILITY, LOW))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_RESOLVED).setEffort(2L).setResolution(RESOLUTION_WONT_FIX).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));

    db.issues().insertNewCodeReferenceIssue(issueInNewCodePeriod);

    Collection<IssueImpactGroupDto> result = underTest.selectIssueImpactGroupsByComponent(db.getSession(), file, -1L);

    assertThat(result).hasSize(3);
    assertThat(result.stream().filter(IssueImpactGroupDto::isInLeak)).hasSize(2);
    assertThat(result.stream().mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(3);

    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == SECURITY).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(2);
    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == MAINTAINABILITY).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(1);

    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == SECURITY && g.isInLeak()).mapToDouble(IssueImpactGroupDto::getEffort).sum()).isEqualTo(1d);
    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == MAINTAINABILITY && g.isInLeak()).mapToDouble(IssueImpactGroupDto::getEffort).sum()).isEqualTo(1d);
    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == SECURITY && !g.isInLeak()).mapToDouble(IssueImpactGroupDto::getEffort).sum()).isEqualTo(2d);

    assertThat(result.stream().filter(g -> g.getSeverity() == HIGH).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(2);
    assertThat(result.stream().filter(g -> g.getSeverity() == LOW).mapToLong(IssueImpactGroupDto::getCount).sum()).isOne();

    assertThat(result.stream().filter(g -> STATUS_OPEN.equals(g.getStatus())).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(2);
    assertThat(result.stream().filter(g -> STATUS_REOPENED.equals(g.getStatus())).mapToLong(IssueImpactGroupDto::getCount).sum()).isZero();
    assertThat(result.stream().filter(g -> STATUS_RESOLVED.equals(g.getStatus())).mapToLong(IssueImpactGroupDto::getCount).sum()).isOne();

    assertThat(result.stream().filter(g -> RESOLUTION_WONT_FIX.equals(g.getResolution())).mapToLong(IssueImpactGroupDto::getCount).sum()).isOne();

    assertThat(result.stream().filter(IssueImpactGroupDto::isInLeak).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(2);
    assertThat(result.stream().filter(g -> g.isInLeak() && g.getSoftwareQuality() == SECURITY).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> g.isInLeak() && g.getSoftwareQuality() == MAINTAINABILITY).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(1);
  }

  @NotNull
  private static ImpactDto createImpact(SoftwareQuality softwareQuality, Severity high) {
    return new ImpactDto().setSoftwareQuality(softwareQuality).setSeverity(high);
  }

  @Test
  void selectIssueImpactGroupsByComponent_whenComponentWithNoIssues_shouldReturnEmpty() {
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));

    Collection<IssueImpactGroupDto> groups = underTest.selectIssueImpactGroupsByComponent(db.getSession(), file, 1_000L);

    assertThat(groups).isEmpty();
  }

  @Test
  void selectIssueImpactGroupsByComponent_whenSandboxIssues_shouldExcludeThem() {
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));
    RuleDto rule = db.rules().insert();
    
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_OPEN).setEffort(60L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_IN_SANDBOX).setEffort(60L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_RESOLVED).setResolution(RESOLUTION_WONT_FIX).setEffort(60L).replaceAllImpacts(List.of(createImpact(MAINTAINABILITY, MEDIUM))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_IN_SANDBOX).setResolution(null).setEffort(60L).replaceAllImpacts(List.of(createImpact(MAINTAINABILITY, MEDIUM))));

    Collection<IssueImpactGroupDto> result = underTest.selectIssueImpactGroupsByComponent(db.getSession(), file, Long.MAX_VALUE);

    assertThat(result).hasSize(2);
    assertThat(result.stream().mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(2);
    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == SECURITY).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> g.getSoftwareQuality() == MAINTAINABILITY).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> STATUS_OPEN.equals(g.getStatus())).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> STATUS_RESOLVED.equals(g.getStatus())).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(1);
  }

  @Test
  void selectIssueImpactSeverityGroupsByComponent_whenSandboxIssues_shouldExcludeThem() {
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));
    RuleDto rule = db.rules().insert();
    
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_OPEN).setEffort(60L).replaceAllImpacts(List.of(createImpact(RELIABILITY, BLOCKER))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_IN_SANDBOX).setEffort(60L).replaceAllImpacts(List.of(createImpact(RELIABILITY, BLOCKER))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_RESOLVED).setResolution(RESOLUTION_WONT_FIX).setEffort(60L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH), createImpact(MAINTAINABILITY, INFO))));
    db.issues().insert(rule, project, file,
      i -> i.setStatus(STATUS_IN_SANDBOX).setResolution(null).setEffort(60L).replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));

    Collection<IssueImpactSeverityGroupDto> result = underTest.selectIssueImpactSeverityGroupsByComponent(db.getSession(), file, Long.MAX_VALUE);

    assertThat(result).hasSize(3);
    assertThat(result.stream().mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(3);
    assertThat(result.stream().filter(g -> g.getSeverity() == BLOCKER).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> g.getSeverity() == HIGH).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> g.getSeverity() == INFO).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(1);
  }

  @Test
  void selectIssueImpactGroupsByComponent_whenSecurityHotspots_shouldExcludeThem() {
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));
    RuleDto rule = db.rules().insert();

    db.issues().insert(rule, project, file,
      i -> i.setType(RuleType.SECURITY_HOTSPOT).setStatus(STATUS_TO_REVIEW).setResolution(null).setEffort(60L)
        .replaceAllImpacts(List.of(createImpact(SECURITY, LOW))));
    db.issues().insert(rule, project, file,
      i -> i.setType(RuleType.VULNERABILITY).setStatus(STATUS_OPEN).setEffort(60L)
        .replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));

    Collection<IssueImpactGroupDto> result = underTest.selectIssueImpactGroupsByComponent(db.getSession(), file, Long.MAX_VALUE);

    assertThat(result).hasSize(1);
    assertThat(result.stream().mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> g.getSeverity() == HIGH).mapToLong(IssueImpactGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> g.getSeverity() == LOW)).isEmpty();
  }

  @Test
  void selectIssueImpactSeverityGroupsByComponent_whenSecurityHotspots_shouldExcludeThem() {
    ComponentDto project = db.components().insertPublicProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(ComponentTesting.newFileDto(project));
    RuleDto rule = db.rules().insert();

    db.issues().insert(rule, project, file,
      i -> i.setType(RuleType.SECURITY_HOTSPOT).setStatus(STATUS_TO_REVIEW).setResolution(null).setEffort(60L)
        .replaceAllImpacts(List.of(createImpact(SECURITY, LOW))));
    db.issues().insert(rule, project, file,
      i -> i.setType(RuleType.VULNERABILITY).setStatus(STATUS_OPEN).setEffort(60L)
        .replaceAllImpacts(List.of(createImpact(SECURITY, HIGH))));

    Collection<IssueImpactSeverityGroupDto> result = underTest.selectIssueImpactSeverityGroupsByComponent(db.getSession(), file, Long.MAX_VALUE);

    assertThat(result).hasSize(1);
    assertThat(result.stream().mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> g.getSeverity() == HIGH).mapToLong(IssueImpactSeverityGroupDto::getCount).sum()).isEqualTo(1);
    assertThat(result.stream().filter(g -> g.getSeverity() == LOW)).isEmpty();
  }

  @Test
  void selectByKey_givenOneIssueNewOnReferenceBranch_selectOneIssueWithNewOnReferenceBranch() {
    underTest.insert(db.getSession(), newIssueDto(ISSUE_KEY1)
      .setMessage("the message")
      .setRuleUuid(RULE.getUuid())
      .setComponentUuid(FILE_UUID)
      .setProjectUuid(PROJECT_UUID)
      .setQuickFixAvailable(true));
    underTest.insert(db.getSession(), newIssueDto(ISSUE_KEY2)
      .setMessage("the message")
      .setRuleUuid(RULE.getUuid())
      .setComponentUuid(FILE_UUID)
      .setProjectUuid(PROJECT_UUID)
      .setQuickFixAvailable(true));
    IssueDto issue1 = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    IssueDto issue2 = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY2);

    assertThat(issue1.isNewCodeReferenceIssue()).isFalse();
    assertThat(issue2.isNewCodeReferenceIssue()).isFalse();

    underTest.insertAsNewCodeOnReferenceBranch(db.getSession(), newCodeReferenceIssue(issue1));

    assertThat(underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1).isNewCodeReferenceIssue()).isTrue();
    assertThat(underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY2).isNewCodeReferenceIssue()).isFalse();

    underTest.deleteAsNewCodeOnReferenceBranch(db.getSession(), ISSUE_KEY1);
    assertThat(underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1).isNewCodeReferenceIssue()).isFalse();
  }

  @Test
  void selectByKey_givenOneIssueWithoutRuleDescriptionContextKey_returnsEmptyOptional() {
    underTest.insert(db.getSession(), createIssueWithKey(ISSUE_KEY1)
      .setRuleDescriptionContextKey(null));
    IssueDto issue1 = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);

    assertThat(issue1.getOptionalRuleDescriptionContextKey()).isEmpty();
  }

  @Test
  void selectByKey_givenOneIssueWithRuleDescriptionContextKey_returnsContextKey() {
    underTest.insert(db.getSession(), createIssueWithKey(ISSUE_KEY1)
      .setRuleDescriptionContextKey(TEST_CONTEXT_KEY));

    IssueDto issue1 = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);

    assertThat(issue1.getOptionalRuleDescriptionContextKey()).contains(TEST_CONTEXT_KEY);
  }

  @Test
  void insert_shouldInsertBatchIssuesWithImpacts() {
    ImpactDto impact1 = new ImpactDto()
      .setSoftwareQuality(MAINTAINABILITY)
      .setSeverity(HIGH)
      .setManualSeverity(false);
    ImpactDto impact2 = new ImpactDto()
      .setSoftwareQuality(SECURITY)
      .setSeverity(LOW)
      .setManualSeverity(true);
    IssueDto issue1 = createIssueWithKey(ISSUE_KEY1)
      .addImpact(impact1)
      .addImpact(impact2);
    IssueDto issue2 = createIssueWithKey(ISSUE_KEY2);
    underTest.insert(db.getSession(), issue1, issue2);

    List<IssueDto> issueDtos = underTest.selectByKeys(db.getSession(), Set.of(ISSUE_KEY1, ISSUE_KEY2));
    assertThat(issueDtos)
      .extracting(IssueDto::getKey)
      .containsExactlyInAnyOrder(ISSUE_KEY1, ISSUE_KEY2);
    assertThat(issueDtos).filteredOn(issueDto -> issueDto.getKey().equals(ISSUE_KEY1))
      .flatExtracting(IssueDto::getImpacts)
      .containsExactlyInAnyOrder(impact1, impact2)
      .doesNotContainNull();
  }

  @Test
  void deleteIssueImpacts_shouldDeleteOnlyImpactsOfIssue() {
    ImpactDto impact1 = new ImpactDto()
      .setSoftwareQuality(MAINTAINABILITY)
      .setSeverity(HIGH);
    ImpactDto impact2 = new ImpactDto()
      .setSoftwareQuality(SECURITY)
      .setSeverity(LOW);
    IssueDto issue1 = createIssueWithKey(ISSUE_KEY1)
      .addImpact(impact1)
      .addImpact(impact2);
    underTest.insert(db.getSession(), issue1);
    underTest.deleteIssueImpacts(db.getSession(), issue1);

    Optional<IssueDto> issueDto = underTest.selectByKey(db.getSession(), ISSUE_KEY1);
    assertThat(issueDto).isPresent()
      .get()
      .extracting(IssueDto::getImpacts)
      .satisfies(impactDtos -> assertThat(impactDtos).isEmpty());
  }

  @Test
  void updateWithoutIssueImpacts_shouldNotReplaceIssueImpacts() {
    ImpactDto impact1 = new ImpactDto()
      .setSoftwareQuality(MAINTAINABILITY)
      .setSeverity(HIGH);
    ImpactDto impact2 = new ImpactDto()
      .setSoftwareQuality(SECURITY)
      .setSeverity(LOW)
      .setManualSeverity(true);
    IssueDto issue1 = createIssueWithKey(ISSUE_KEY1)
      .addImpact(impact1)
      .addImpact(impact2);
    underTest.insert(db.getSession(), issue1);

    issue1.setResolution(RESOLUTION_FALSE_POSITIVE);

    underTest.updateWithoutIssueImpacts(db.getSession(), issue1);

    Optional<IssueDto> issueDto = underTest.selectByKey(db.getSession(), ISSUE_KEY1);
    assertThat(issueDto).isPresent()
      .get()
      .satisfies(i -> assertThat(i.getResolution()).isEqualTo(RESOLUTION_FALSE_POSITIVE))
      .extracting(IssueDto::getImpacts)
      .satisfies(impactDtos -> assertThat(impactDtos).extracting(ImpactDto::getSoftwareQuality, ImpactDto::getSeverity)
        .containsExactlyInAnyOrder(tuple(MAINTAINABILITY, HIGH), tuple(SECURITY, LOW)));
  }

  @Test
  void update_whenUpdatingRuleDescriptionContextKeyToNull_returnsEmptyContextKey() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setRuleDescriptionContextKey(TEST_CONTEXT_KEY);
    underTest.insert(db.getSession(), issue);

    issue.setRuleDescriptionContextKey(null);
    underTest.update(db.getSession(), issue);

    issue = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(issue.getOptionalRuleDescriptionContextKey()).isEmpty();
  }

  @Test
  void update_whenUpdatingRuleDescriptionContextKeyToNotNull_returnsContextKey() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setRuleDescriptionContextKey(null);
    underTest.insert(db.getSession(), issue);

    issue.setRuleDescriptionContextKey(TEST_CONTEXT_KEY);
    underTest.update(db.getSession(), issue);

    issue = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(issue.getOptionalRuleDescriptionContextKey()).contains(TEST_CONTEXT_KEY);
  }

  @Test
  void update_givenOneIssueWithoutRuleDescriptionContextKey_returnsContextKey() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setRuleDescriptionContextKey(TEST_CONTEXT_KEY);
    underTest.insert(db.getSession(), issue);

    issue.setRuleDescriptionContextKey(null);
    underTest.update(db.getSession(), issue);

    issue = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(issue.getOptionalRuleDescriptionContextKey()).isEmpty();

    issue.setRuleDescriptionContextKey(TEST_CONTEXT_KEY);
    underTest.update(db.getSession(), issue);

    issue = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(issue.getOptionalRuleDescriptionContextKey()).contains(TEST_CONTEXT_KEY);
  }

  @Test
  void selectIssueKeysByQuery_shouldBePaginated() {
    List<IssueDto> issues = generateIssues(10, i -> createIssueWithKey("i-" + i));
    issues.forEach(issue -> underTest.insert(db.getSession(), issue));

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().project(PROJECT_KEY).build(),
      Pagination.forPage(2).andSize(3));

    assertThat(results.stream().toList()).hasSize(3);
  }

  @Test
  void selectIssueKeysByQuery_whenFilteredByBranch_shouldGetOnlyBranchIssues() {
    BranchDto branchDto = ComponentTesting.newBranchDto(PROJECT_UUID, BRANCH);
    ComponentDto branch = db.components().insertProjectBranch(projectDto, branchDto);
    ComponentDto branchFile = db.components().insertComponent(newFileDto(branch));
    List<IssueDto> mainBranchIssues = generateIssues(3, i -> createIssueWithKey("i-" + i));
    List<IssueDto> otherBranchIssues = generateIssues(3, i -> createIssueWithKey("branch-" + i, branch.uuid(), branchFile.uuid()));
    Stream.concat(mainBranchIssues.stream(), otherBranchIssues.stream())
      .forEach(issue -> underTest.insert(db.getSession(), issue));

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().project(PROJECT_KEY).branch(branchDto.getKey()).build(),
      Pagination.forPage(1).andSize(6));

    List<String> expectedKeys = List.of("branch-0", "branch-1", "branch-2");
    assertThat(results.stream().toList()).containsExactlyInAnyOrderElementsOf(expectedKeys);
  }

  @Test
  void selectIssueKeysByQuery_whenFilteredByPullRequest_shouldGetOnlyPRIssues() {
    BranchDto pullRequestDto = ComponentTesting.newBranchDto(PROJECT_UUID, PULL_REQUEST);
    ComponentDto branch = db.components().insertProjectBranch(projectDto, pullRequestDto);
    ComponentDto branchFile = db.components().insertComponent(newFileDto(branch));
    List<IssueDto> mainBranchIssues = generateIssues(3, i -> createIssueWithKey("i-" + i));
    List<IssueDto> otherBranchIssues = generateIssues(3, i -> createIssueWithKey("pr-" + i, branch.uuid(), branchFile.uuid()));
    Stream.concat(mainBranchIssues.stream(), otherBranchIssues.stream())
      .forEach(issue -> underTest.insert(db.getSession(), issue));

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().project(PROJECT_KEY).pullRequest(pullRequestDto.getKey()).build(),
      Pagination.forPage(1).andSize(6));

    List<String> expectedKeys = List.of("pr-0", "pr-1", "pr-2");
    assertThat(results.stream().toList()).containsExactlyInAnyOrderElementsOf(expectedKeys);
  }

  @Test
  void selectIssueKeysByQuery_whenFilteredByTypes_shouldGetIssuesWithSpecifiedTypes() {
    List<IssueDto> bugs = generateIssues(3, i -> createIssueWithKey("bug-" + i).setType(RuleType.BUG));
    List<IssueDto> codeSmells = generateIssues(3, i -> createIssueWithKey("codesmell-" + i).setType(RuleType.CODE_SMELL));
    Stream.of(bugs, codeSmells)
      .flatMap(Collection::stream)
      .forEach(issue -> underTest.insert(db.getSession(), issue));

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().project(PROJECT_KEY).types(List.of(RuleType.BUG.getDbConstant())).build(),
      Pagination.forPage(1).andSize(10));

    List<String> expectedKeys = List.of("bug-0", "bug-1", "bug-2");
    assertThat(results.stream().toList()).containsExactlyInAnyOrderElementsOf(expectedKeys);
  }

  @Test
  void selectIssueKeysByQuery_whenFilteredByFilteredStatuses_shouldGetIssuesWithoutSpecifiedStatuses() {
    List<IssueDto> openIssues = generateIssues(3, i -> createIssueWithKey("open-" + i).setStatus("OPEN"));
    List<IssueDto> closedIssues = generateIssues(3, i -> createIssueWithKey("closed-" + i).setStatus("CLOSED"));
    List<IssueDto> resolvedIssues = generateIssues(3, i -> createIssueWithKey("resolved-" + i).setStatus("RESOLVED"));
    Stream.of(openIssues, closedIssues, resolvedIssues)
      .flatMap(Collection::stream)
      .forEach(issue -> underTest.insert(db.getSession(), issue));

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().project(PROJECT_KEY).statuses(List.of("OPEN")).build(),
      Pagination.forPage(1).andSize(10));

    List<String> expectedKeys = List.of("open-0", "open-1", "open-2");
    assertThat(results.stream().toList()).containsExactlyInAnyOrderElementsOf(expectedKeys);
  }

  @Test
  void selectIssueKeysByQuery_whenFilteredByFilteredResolutions_shouldGetIssuesWithoutSpecifiedResolution() {
    List<IssueDto> unresolvedIssues = generateIssues(3, i -> createIssueWithKey("open-" + i).setResolution(null));
    List<IssueDto> wontfixIssues = generateIssues(3, i -> createIssueWithKey("wf-" + i).setResolution("WONTFIX"));
    List<IssueDto> falsePositiveIssues = generateIssues(3, i -> createIssueWithKey("fp-" + i).setResolution("FALSE-POSITIVE"));
    Stream.of(unresolvedIssues, wontfixIssues, falsePositiveIssues)
      .flatMap(Collection::stream)
      .forEach(issue -> underTest.insert(db.getSession(), issue));

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().project(PROJECT_KEY).resolutions(List.of("WONTFIX")).build(),
      Pagination.forPage(1).andSize(10));

    List<String> expectedKeys = List.of("wf-0", "wf-1", "wf-2");
    assertThat(results.stream().toList()).containsExactlyInAnyOrderElementsOf(expectedKeys);
  }

  @Test
  void selectIssueKeysByQuery_whenFilteredByFileComponent_shouldGetIssuesWithinFileOnly() {
    ComponentDto otherFileDto = db.components().insertComponent(newFileDto(projectDto).setUuid("OTHER_UUID").setKey("OTHER_KEY"));
    List<IssueDto> fromFileIssues = generateIssues(3, i -> createIssueWithKey("file-" + i));
    List<IssueDto> fromOtherFileIssues = generateIssues(3, i -> createIssueWithKey("otherfile-" + i, PROJECT_UUID, otherFileDto.uuid()));
    Stream.of(fromFileIssues, fromOtherFileIssues)
      .flatMap(Collection::stream)
      .forEach(issue -> underTest.insert(db.getSession(), issue));

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().component(otherFileDto.getKey()).build(),
      Pagination.forPage(1).andSize(10));

    List<String> expectedKeys = List.of("otherfile-0", "otherfile-1", "otherfile-2");
    assertThat(results.stream().toList()).containsExactlyInAnyOrderElementsOf(expectedKeys);
  }

  @Test
  void selectIssueKeysByQuery_whenFilteredWithInNewCodeReference_shouldGetNewCodeReferenceIssues() {
    List<IssueDto> issues = generateIssues(3, i -> createIssueWithKey("i-" + i));
    List<IssueDto> newCodeRefIssues = generateIssues(3, i -> createIssueWithKey("newCodeRef-" + i));
    Stream.of(issues, newCodeRefIssues)
      .flatMap(Collection::stream)
      .forEach(issue -> underTest.insert(db.getSession(), issue));
    newCodeRefIssues.forEach(issue -> db.issues().insertNewCodeReferenceIssue(issue));

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().project(PROJECT_KEY).newCodeOnReference(true).build(),
      Pagination.forPage(1).andSize(10));

    List<String> expectedKeys = List.of("newCodeRef-0", "newCodeRef-1", "newCodeRef-2");
    assertThat(results.stream().toList()).containsExactlyInAnyOrderElementsOf(expectedKeys);
  }

  @Test
  void selectIssueKeysByQuery_whenFilteredWithCreatedAfter_shouldGetIssuesCreatedAfterDate() {
    List<IssueDto> createdBeforeIssues = generateIssues(3,
      i -> createIssueWithKey("createdBefore-" + i).setResolution(null).setIssueCreationDate(new Date(1_400_000_000_000L)));
    List<IssueDto> createdAfterIssues = generateIssues(3,
      i -> createIssueWithKey("createdAfter-" + i).setResolution(null).setIssueCreationDate(new Date(1_420_000_000_000L)));
    Stream.of(createdBeforeIssues, createdAfterIssues)
      .flatMap(Collection::stream)
      .forEach(issue -> underTest.insert(db.getSession(), issue));

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().project(PROJECT_KEY).createdAfter(1_410_000_000_000L).build(),
      Pagination.forPage(1).andSize(10));

    List<String> expectedKeys = List.of("createdAfter-0", "createdAfter-1", "createdAfter-2");
    assertThat(results.stream().toList()).containsExactlyInAnyOrderElementsOf(expectedKeys);
  }

  @Test
  void selectIssueKeysByQuery_whenFilteredWithSoftwareQualities_shouldGetThoseIssuesOnly() {
    prepareTables(); // One of the issues has software quality impact: SECURITY

    List<String> results = underTest.selectIssueKeysByQuery(
      db.getSession(),
      newIssueListQueryBuilder().project(PROJECT_KEY).softwareQualities(List.of("SECURITY")).build(),
      Pagination.forPage(1).andSize(10));

    List<String> expectedKeys = List.of("I1");
    assertThat(results.stream().toList()).containsExactlyInAnyOrderElementsOf(expectedKeys);
  }

  @Test
  void updateIfBeforeSelectedDate_whenCalledWithBeforeSelectDate_shouldUpdateImpacts() {
    prepareTables();
    IssueDto issueDto = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1)
      .setSelectedAt(1_440_000_000_000L);

    boolean isUpdated = underTest.updateIfBeforeSelectedDate(db.getSession(), issueDto);

    assertThat(isUpdated).isTrue();
  }

  @Test
  void updateIfBeforeSelectedDate_whenCalledWithAfterSelectDate_shouldNotUpdateImpacts() {
    prepareTables();
    IssueDto issueDto = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1)
      .setSelectedAt(1_400_000_000_000L)
      .replaceAllImpacts(List.of(createImpact(RELIABILITY, LOW)));

    underTest.updateIfBeforeSelectedDate(db.getSession(), issueDto);

    assertThat(underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1).getImpacts()).extracting(ImpactDto::getSoftwareQuality, ImpactDto::getSeverity)
      .containsExactlyInAnyOrder(tuple(RELIABILITY, MEDIUM), tuple(SECURITY, LOW));
  }

  @Test
  void insert_shouldPersistScannerProducer_whenProducerNotSet() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1);
    underTest.insert(db.getSession(), issue);

    IssueDto selected = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(selected.getIssueProducer()).isEqualTo(IssueProducer.SCANNER);
  }

  @Test
  void insert_shouldPersistHunterAgentProducer_whenSet() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setIssueProducer(IssueProducer.HUNTER_AGENT);
    underTest.insert(db.getSession(), issue);

    IssueDto selected = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(selected.getIssueProducer()).isEqualTo(IssueProducer.HUNTER_AGENT);
  }

  @Test
  void update_shouldNotChangeProducer_whenUpdatingHunterOwnedIssue() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setIssueProducer(IssueProducer.HUNTER_AGENT);
    underTest.insert(db.getSession(), issue);

    issue.setMessage("updated via generic update");
    underTest.update(db.getSession(), issue);

    IssueDto updated = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(updated.getMessage()).isEqualTo("updated via generic update");
    assertThat(updated.getIssueProducer()).isEqualTo(IssueProducer.HUNTER_AGENT);
  }

  @Test
  void updateIfBeforeSelectedDate_shouldNotChangeProducer() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setIssueProducer(IssueProducer.HUNTER_AGENT);
    underTest.insert(db.getSession(), issue);

    IssueDto issueToUpdate = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1)
      .setMessage("updated via updateIfBeforeSelectedDate")
      .setSelectedAt(1_440_000_000_000L);
    boolean isUpdated = underTest.updateIfBeforeSelectedDate(db.getSession(), issueToUpdate);

    assertThat(isUpdated).isTrue();
    IssueDto updated = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(updated.getMessage()).isEqualTo("updated via updateIfBeforeSelectedDate");
    assertThat(updated.getIssueProducer()).isEqualTo(IssueProducer.HUNTER_AGENT);
  }

  @Test
  void updateHunterAgentIssue_whenHunterOwnedIssue_updatesMutableFields() {
    RuleDto newRule = db.rules().insert();
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setIssueProducer(IssueProducer.HUNTER_AGENT);
    underTest.insert(db.getSession(), issue);

    byte[] newLocations = DbIssues.Locations.newBuilder()
      .setTextRange(DbCommons.TextRange.newBuilder().setStartLine(42).build())
      .build()
      .toByteArray();
    IssueDto toUpdate = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1)
      .setRuleUuid(newRule.getUuid())
      .setSeverity("MINOR")
      .setManualSeverity(true)
      .setMessage("updated message")
      .setLine(42)
      .setLocations(newLocations)
      .setEffort(20L)
      .setStatus(STATUS_CONFIRMED)
      .setResolution(null)
      .setChecksum("newChecksum")
      .setType(RuleType.BUG.getDbConstant())
      .setCleanCodeAttribute(CleanCodeAttribute.CONVENTIONAL);

    underTest.updateHunterAgentIssue(db.getSession(), toUpdate);

    IssueDto updated = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(updated.getRuleUuid()).isEqualTo(newRule.getUuid());
    assertThat(updated.getSeverity()).isEqualTo("MINOR");
    assertThat(updated.isManualSeverity()).isTrue();
    assertThat(updated.getMessage()).isEqualTo("updated message");
    assertThat(updated.getLine()).isEqualTo(42);
    assertThat(updated.getLocations()).isEqualTo(newLocations);
    assertThat(updated.getEffort()).isEqualTo(20L);
    assertThat(updated.getStatus()).isEqualTo(STATUS_CONFIRMED);
    assertThat(updated.getResolution()).isNull();
    assertThat(updated.getChecksum()).isEqualTo("newChecksum");
    assertThat(updated.getType()).isEqualTo(RuleType.BUG.getDbConstant());
    assertThat(updated.getEffectiveCleanCodeAttribute()).isEqualTo(CleanCodeAttribute.CONVENTIONAL);
    assertThat(updated.getIssueProducer()).isEqualTo(IssueProducer.HUNTER_AGENT);
  }

  @Test
  void updateHunterAgentIssue_updatesTagsAndRuleDescriptionContextKey() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setIssueProducer(IssueProducer.HUNTER_AGENT)
      .setTags(List.of("old-tag"))
      .setRuleDescriptionContextKey("old-context");
    underTest.insert(db.getSession(), issue);

    IssueDto toUpdate = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1)
      .setTags(List.of("security", "owasp-a3"))
      .setRuleDescriptionContextKey("new-context");

    underTest.updateHunterAgentIssue(db.getSession(), toUpdate);

    IssueDto updated = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(updated.getTags()).containsExactlyInAnyOrder("security", "owasp-a3");
    assertThat(updated.getOptionalRuleDescriptionContextKey()).contains("new-context");
  }

  @Test
  void updateHunterAgentIssue_whenComponentUuidChanges_movesIssue() {
    ComponentDto otherFile = db.components().insertComponent(newFileDto(projectDto));
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setIssueProducer(IssueProducer.HUNTER_AGENT);
    underTest.insert(db.getSession(), issue);

    IssueDto toUpdate = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1)
      .setComponentUuid(otherFile.uuid());

    underTest.updateHunterAgentIssue(db.getSession(), toUpdate);

    IssueDto updated = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(updated.getComponentUuid()).isEqualTo(otherFile.uuid());
  }

  @Test
  void updateHunterAgentIssue_whenClosing_updatesStatusAndResolution() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setIssueProducer(IssueProducer.HUNTER_AGENT).setStatus(STATUS_OPEN).setResolution(null);
    underTest.insert(db.getSession(), issue);

    IssueDto toClose = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1)
      .setStatus(STATUS_CLOSED)
      .setResolution(RESOLUTION_FIXED)
      .setIssueCloseTime(1_460_000_000_000L);

    underTest.updateHunterAgentIssue(db.getSession(), toClose);

    IssueDto closed = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(closed.getStatus()).isEqualTo(STATUS_CLOSED);
    assertThat(closed.getResolution()).isEqualTo(RESOLUTION_FIXED);
    assertThat(closed.getIssueCloseDate()).isNotNull();
  }

  @Test
  void updateHunterAgentIssue_replacesImpacts() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setIssueProducer(IssueProducer.HUNTER_AGENT)
      .addImpact(createImpact(SECURITY, HIGH));
    underTest.insert(db.getSession(), issue);

    IssueDto toUpdate = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1)
      .replaceAllImpacts(List.of(createImpact(RELIABILITY, LOW)));

    underTest.updateHunterAgentIssue(db.getSession(), toUpdate);

    assertThat(underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1).getImpacts())
      .extracting(ImpactDto::getSoftwareQuality, ImpactDto::getSeverity)
      .containsExactly(tuple(RELIABILITY, LOW));
  }

  @Test
  void updateHunterAgentIssue_whenScannerOwnedIssue_throwsAndLeavesRowAndImpactsUntouched() {
    IssueDto scannerIssue = createIssueWithKey(ISSUE_KEY1).addImpact(createImpact(SECURITY, HIGH));
    underTest.insert(db.getSession(), scannerIssue);

    IssueDto colliding = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1)
      .setMessage("hijacked")
      .replaceAllImpacts(List.of(createImpact(RELIABILITY, LOW)));

    DbSession session = db.getSession();
    assertThatThrownBy(() -> underTest.updateHunterAgentIssue(session, colliding))
      .isInstanceOf(IllegalStateException.class);

    IssueDto untouched = underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1);
    assertThat(untouched.getMessage()).isEqualTo("the message");
    assertThat(untouched.getIssueProducer()).isEqualTo(IssueProducer.SCANNER);
    assertThat(untouched.getImpacts()).extracting(ImpactDto::getSoftwareQuality, ImpactDto::getSeverity)
      .containsExactly(tuple(SECURITY, HIGH));
  }

  @Test
  void updateHunterAgentIssue_whenKeyMissing_throws() {
    IssueDto missing = createIssueWithKey("DOES_NOT_EXIST").setIssueProducer(IssueProducer.HUNTER_AGENT);

    DbSession session = db.getSession();
    assertThatThrownBy(() -> underTest.updateHunterAgentIssue(session, missing))
      .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void insertIssueImpacts_should_insert_all_values() {
    IssueDto issueDto = createIssueWithKey(ISSUE_KEY1);
    ImpactDto impactDto1 = new ImpactDto(MAINTAINABILITY, MEDIUM, true);
    ImpactDto impactDto2 = new ImpactDto(RELIABILITY, HIGH, false);
    issueDto.addImpact(impactDto1);
    issueDto.addImpact(impactDto2);
    underTest.insert(db.getSession(), issueDto);

    assertThat(underTest.selectOrFailByKey(db.getSession(), ISSUE_KEY1).getImpacts()).extracting(ImpactDto::getSoftwareQuality,
      ImpactDto::getSeverity, ImpactDto::isManualSeverity)
      .containsExactlyInAnyOrder(tuple(MAINTAINABILITY, MEDIUM, true), tuple(RELIABILITY, HIGH, false));
  }

  @Test
  void resetFlagFromSonarQubeUpdate_shouldResetFlagAndUpdateTimestamp() {
    RuleDto rule = db.rules().insert();
    ComponentDto project = db.components().insertPrivateProject().getMainBranchComponent();
    ComponentDto file = db.components().insertComponent(newFileDto(project));

    // Insert issues with from_sonarqube_update = true
    db.issues().insert(rule, project, file,
      i -> i.setKee("issue1").setFromSonarQubeUpdate(true).setUpdatedAt(1_000_000_000_000L));
    db.issues().insert(rule, project, file,
      i -> i.setKee("issue2").setFromSonarQubeUpdate(true).setUpdatedAt(1_000_000_000_000L));
    db.issues().insert(rule, project, file,
      i -> i.setKee("issue3").setFromSonarQubeUpdate(true).setUpdatedAt(1_000_000_000_000L));

    // Insert issues with from_sonarqube_update = false
    db.issues().insert(rule, project, file,
      i -> i.setKee("issue4").setFromSonarQubeUpdate(false).setUpdatedAt(1_000_000_000_000L));
    db.issues().insert(rule, project, file,
      i -> i.setKee("issue5").setFromSonarQubeUpdate(false).setUpdatedAt(1_000_000_000_000L));

    // Execute the method under test
    int affectedRows = underTest.resetFlagFromSonarQubeUpdate(db.getSession());
    db.getSession().commit();

    assertThat(affectedRows).isEqualTo(3);

    IssueDto updatedIssue1 = underTest.selectByKey(db.getSession(), "issue1").get();
    IssueDto updatedIssue2 = underTest.selectByKey(db.getSession(), "issue2").get();
    IssueDto updatedIssue3 = underTest.selectByKey(db.getSession(), "issue3").get();

    assertThat(updatedIssue1.isFromSonarQubeUpdate()).isFalse();
    assertThat(updatedIssue2.isFromSonarQubeUpdate()).isFalse();
    assertThat(updatedIssue3.isFromSonarQubeUpdate()).isFalse();

    // Verify that updated_at was changed for affected issues
    assertThat(updatedIssue1.getUpdatedAt()).isGreaterThan(1_000_000_000_000L);
    assertThat(updatedIssue2.getUpdatedAt()).isGreaterThan(1_000_000_000_000L);
    assertThat(updatedIssue3.getUpdatedAt()).isGreaterThan(1_000_000_000_000L);

    // Verify that issues with flag=false remain unchanged
    IssueDto unchangedIssue4 = underTest.selectByKey(db.getSession(), "issue4").get();
    IssueDto unchangedIssue5 = underTest.selectByKey(db.getSession(), "issue5").get();

    assertThat(unchangedIssue4.isFromSonarQubeUpdate()).isFalse();
    assertThat(unchangedIssue5.isFromSonarQubeUpdate()).isFalse();
    assertThat(unchangedIssue4.getUpdatedAt()).isEqualTo(1_000_000_000_000L);
    assertThat(unchangedIssue5.getUpdatedAt()).isEqualTo(1_000_000_000_000L);
  }

  private static IssueDto createIssueWithKey(String issueKey) {
    return createIssueWithKey(issueKey, PROJECT_UUID, FILE_UUID);
  }

  private static IssueDto createIssueWithKey(String issueKey, String branchUuid, String fileUuid) {
    return newIssueDto(issueKey)
      .setMessage("the message")
      .setRuleUuid(RULE.getUuid())
      .setComponentUuid(fileUuid)
      .setProjectUuid(branchUuid)
      .setQuickFixAvailable(false);
  }

  private static IssueDto newIssueDto(String key) {
    IssueDto dto = new IssueDto();
    dto.setComponent(new ComponentDto().setKey("struts:Action").setUuid("component-uuid"));
    dto.setProject(new ComponentDto().setKey("struts").setUuid("project-uuid"));
    dto.setRule(RuleTesting.newRule(RuleKey.of("java", "S001")).setUuid("uuid-200"));
    dto.setKee(key);
    dto.setType(2);
    dto.setLine(500);
    dto.setGap(3.14);
    dto.setEffort(10L);
    dto.setResolution("FIXED");
    dto.setStatus("RESOLVED");
    dto.setSeverity("BLOCKER");
    dto.setAuthorLogin("morgan");
    dto.setAssigneeUuid("karadoc");
    dto.setChecksum("123456789");
    dto.setMessage("the message");
    dto.setMessageFormattings(MESSAGE_FORMATTING);
    dto.setRuleDescriptionContextKey(TEST_CONTEXT_KEY);
    dto.setCreatedAt(1_440_000_000_000L);
    dto.setUpdatedAt(1_440_000_000_000L);
    dto.setIssueCreationTime(1_450_000_000_000L);
    dto.setIssueUpdateTime(1_450_000_000_000L);
    dto.setIssueCloseTime(1_450_000_000_000L);
    dto.setTags(Set.of("tag1", "tag2"));
    dto.setInternalTags(Set.of("internalTag1", "internalTag2"));
    dto.setCodeVariants(Set.of("variant1", "variant2"));
    return dto;
  }

  private void prepareTables() {
    underTest.insert(db.getSession(), newIssueDto(ISSUE_KEY1)
      .setMessage("the message")
      .setRuleUuid(RULE.getUuid())
      .setComponentUuid(FILE_UUID)
      .setProjectUuid(PROJECT_UUID)
      .setAssigneeUuid(userDto.getUuid())
      .addImpact(newIssueImpact(RELIABILITY, MEDIUM))
      .addImpact(newIssueImpact(SECURITY, LOW)));
    underTest.insert(db.getSession(), newIssueDto(ISSUE_KEY2)
      .setRuleUuid(RULE.getUuid())
      .setComponentUuid(FILE_UUID)
      .setStatus("CLOSED")
      .setProjectUuid(PROJECT_UUID));
    db.getSession().commit();
  }

  @Test
  void countSandboxIssuesPerProject() {
    // Create additional projects for testing
    ProjectData projectData1 = db.components().insertPrivateProject();
    ProjectData projectData2 = db.components().insertPrivateProject();
    ComponentDto project1 = projectData1.getMainBranchComponent();
    ComponentDto project2 = projectData2.getMainBranchComponent();

    // Create files in each project
    ComponentDto file1 = db.components().insertComponent(newFileDto(project1));
    ComponentDto fileInProject2 = db.components().insertComponent(newFileDto(project2));

    // Create additional rules for testing
    RuleDto rule1 = db.rules().insert(r -> r.setType(RuleType.CODE_SMELL));
    RuleDto rule2 = db.rules().insert(r -> r.setType(RuleType.BUG));

    // Insert sandbox issues in different projects
    // 3 sandbox issues in original project (projectDto)
    underTest.insert(db.getSession(), createIssueWithKey("sandbox1", projectDto.uuid(), FILE_UUID)
      .setRuleUuid(rule1.getUuid()).setStatus(STATUS_IN_SANDBOX));
    underTest.insert(db.getSession(), createIssueWithKey("sandbox2", projectDto.uuid(), FILE_UUID)
      .setRuleUuid(rule2.getUuid()).setStatus(STATUS_IN_SANDBOX));
    underTest.insert(db.getSession(), createIssueWithKey("sandbox3", projectDto.uuid(), FILE_UUID)
      .setRuleUuid(RULE.getUuid()).setStatus(STATUS_IN_SANDBOX));

    // 2 sandbox issues in project1
    underTest.insert(db.getSession(), createIssueWithKey("sandbox4", project1.uuid(), file1.uuid())
      .setRuleUuid(rule1.getUuid()).setStatus(STATUS_IN_SANDBOX));
    underTest.insert(db.getSession(), createIssueWithKey("sandbox5", project1.uuid(), file1.uuid())
      .setRuleUuid(RULE.getUuid()).setStatus(STATUS_IN_SANDBOX));

    // 1 sandbox issue in project2
    underTest.insert(db.getSession(), createIssueWithKey("sandbox6", project2.uuid(), fileInProject2.uuid())
      .setRuleUuid(rule2.getUuid()).setStatus(STATUS_IN_SANDBOX));

    // Insert non-sandbox issues that should not be counted
    underTest.insert(db.getSession(), createIssueWithKey("open1", projectDto.uuid(), FILE_UUID)
      .setRuleUuid(rule1.getUuid()).setStatus(STATUS_OPEN));
    underTest.insert(db.getSession(), createIssueWithKey("closed1", project1.uuid(), file1.uuid())
      .setRuleUuid(rule2.getUuid()).setStatus(STATUS_CLOSED));

    db.getSession().commit();

    // Execute the method under test
    List<IssueCount> result = underTest.countSandboxIssuesPerProject(db.getSession());

    // Verify results
    assertThat(result).hasSize(3);
    assertThat(result)
      .extracting(IssueCount::getProjectUuid, IssueCount::getCount)
      .containsExactlyInAnyOrder(
        tuple(projectData.projectUuid(), 3),
        tuple(projectData1.projectUuid(), 2),
        tuple(projectData2.projectUuid(), 1)
      );
  }

  @Test
  void insert_shouldPersistDeferralDate() {
    underTest.insert(db.getSession(), createIssueWithKey(ISSUE_KEY1).setStatus(STATUS_IN_SANDBOX).setDeferralDate(1_500_000_000_000L));
    db.getSession().commit();

    Optional<IssueDto> issueDto = underTest.selectByKey(db.getSession(), ISSUE_KEY1);

    assertThat(issueDto).isPresent().get().extracting(IssueDto::getDeferralDate).isEqualTo(1_500_000_000_000L);
  }

  @Test
  void update_shouldPersistDeferralDate() {
    IssueDto issue = createIssueWithKey(ISSUE_KEY1).setStatus(STATUS_IN_SANDBOX).setDeferralDate(1_500_000_000_000L);
    underTest.insert(db.getSession(), issue);

    issue.setDeferralDate(1_600_000_000_000L);
    underTest.update(db.getSession(), issue);

    Optional<IssueDto> issueDto = underTest.selectByKey(db.getSession(), ISSUE_KEY1);
    assertThat(issueDto).isPresent().get().extracting(IssueDto::getDeferralDate).isEqualTo(1_600_000_000_000L);
  }

  @Test
  void selectBranchUuidsWithSandboxDeferredIssues_shouldReturnOnlyBranchesWithDueSandboxedIssues() {
    long now = 2_000_000L;

    ProjectData projectData1 = db.components().insertPrivateProject();
    ProjectData projectData2 = db.components().insertPrivateProject();
    ProjectData projectData3 = db.components().insertPrivateProject();
    ComponentDto project1 = projectData1.getMainBranchComponent();
    ComponentDto project2 = projectData2.getMainBranchComponent();
    ComponentDto project3 = projectData3.getMainBranchComponent();
    ComponentDto file1 = db.components().insertComponent(newFileDto(project1));
    ComponentDto file2 = db.components().insertComponent(newFileDto(project2));
    ComponentDto file3 = db.components().insertComponent(newFileDto(project3));

    // project1: due sandboxed issue
    underTest.insert(db.getSession(), createIssueWithKey("due1", project1.uuid(), file1.uuid())
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(now - 1000));
    // project2: due sandboxed issue exactly at now
    underTest.insert(db.getSession(), createIssueWithKey("due2", project2.uuid(), file2.uuid())
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(now));
    // project3: not-yet-due sandboxed issue
    underTest.insert(db.getSession(), createIssueWithKey("notdue", project3.uuid(), file3.uuid())
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(now + 1000));
    // project3: non-sandboxed issue with a past deferral date (should never happen, but must not surface)
    underTest.insert(db.getSession(), createIssueWithKey("open-with-date", project3.uuid(), file3.uuid())
      .setStatus(STATUS_OPEN).setDeferralDate(now - 1000));
    // project3: sandboxed issue with no deferral date at all
    underTest.insert(db.getSession(), createIssueWithKey("nulldate", project3.uuid(), file3.uuid())
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(null));

    db.getSession().commit();

    List<String> result = underTest.selectBranchUuidsWithSandboxDeferredIssues(db.getSession(), now);

    assertThat(result).containsExactlyInAnyOrder(project1.uuid(), project2.uuid());
  }

  @Test
  void selectSandboxDeferredIssueKeys_shouldReturnOnlyDueSandboxedIssuesForRequestedBranch() {
    long now = 2_000_000L;

    ProjectData otherProjectData = db.components().insertPrivateProject();
    ComponentDto otherProject = otherProjectData.getMainBranchComponent();
    ComponentDto otherFile = db.components().insertComponent(newFileDto(otherProject));

    // due, in sandbox, on the requested branch -> returned
    underTest.insert(db.getSession(), createIssueWithKey("due1", projectDto.uuid(), FILE_UUID)
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(now - 1000));
    // not yet due, in sandbox, on the requested branch -> excluded
    underTest.insert(db.getSession(), createIssueWithKey("notdue", projectDto.uuid(), FILE_UUID)
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(now + 1000));
    // due, but not in sandbox anymore, on the requested branch -> excluded
    underTest.insert(db.getSession(), createIssueWithKey("resolved", projectDto.uuid(), FILE_UUID)
      .setStatus(STATUS_OPEN).setDeferralDate(now - 1000));
    // due, in sandbox, but null deferral date -> excluded
    underTest.insert(db.getSession(), createIssueWithKey("nulldate", projectDto.uuid(), FILE_UUID)
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(null));
    // due, in sandbox, but on a different branch -> excluded
    underTest.insert(db.getSession(), createIssueWithKey("otherbranch", otherProject.uuid(), otherFile.uuid())
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(now - 1000));

    db.getSession().commit();

    List<String> result = underTest.selectSandboxDeferredIssueKeys(db.getSession(), projectDto.uuid(), now, 100);

    assertThat(result).containsExactly("due1");
  }

  @Test
  void selectSandboxDeferredIssueKeys_shouldCapAtLimitAndDrainOldestFirst() {
    long now = 2_000_000L;

    underTest.insert(db.getSession(), createIssueWithKey("due-old", projectDto.uuid(), FILE_UUID)
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(now - 2000));
    underTest.insert(db.getSession(), createIssueWithKey("due-mid", projectDto.uuid(), FILE_UUID)
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(now - 1000));
    underTest.insert(db.getSession(), createIssueWithKey("due-new", projectDto.uuid(), FILE_UUID)
      .setStatus(STATUS_IN_SANDBOX).setDeferralDate(now));

    db.getSession().commit();

    List<String> result = underTest.selectSandboxDeferredIssueKeys(db.getSession(), projectDto.uuid(), now, 2);

    assertThat(result).containsExactly("due-old", "due-mid");
  }

  @Test
  void countIssuesByStatusOnMainBranches() {
    ProjectData projectData1 = db.components().insertPrivateProject();
    ProjectData projectData2 = db.components().insertPrivateProject();
    ComponentDto project1 = projectData1.getMainBranchComponent();
    ComponentDto project2 = projectData2.getMainBranchComponent();

    ComponentDto mainFile = db.components().insertComponent(newFileDto(projectDto));
    ComponentDto file1 = db.components().insertComponent(newFileDto(project1));
    ComponentDto file2 = db.components().insertComponent(newFileDto(project2));

    RuleDto rule1 = db.rules().insert(r -> r.setType(RuleType.CODE_SMELL));
    RuleDto rule2 = db.rules().insert(r -> r.setType(RuleType.BUG));
    RuleDto hotspotRule = db.rules().insert(r -> r.setType(RuleType.SECURITY_HOTSPOT));

    // Insert issues on main branches with different status/resolution combinations
    // OPEN issues (status=OPEN, resolution=null)
    db.issues().insert(rule1, projectDto, mainFile, i -> i.setKee("open1")
      .setStatus(STATUS_OPEN).setResolution(null).setType(RuleType.CODE_SMELL));
    db.issues().insert(rule2, project1, file1, i -> i.setKee("open2")
      .setStatus(STATUS_OPEN).setResolution(null).setType(RuleType.BUG));

    // CONFIRMED issues (status=CONFIRMED, resolution=null)
    db.issues().insert(rule1, project2, file2, i -> i.setKee("confirmed1")
      .setStatus(STATUS_CONFIRMED).setResolution(null).setType(RuleType.CODE_SMELL));

    // FIXED issues (status=CLOSED, resolution=FIXED)
    db.issues().insert(rule2, projectDto, mainFile, i -> i.setKee("fixed1")
      .setStatus(STATUS_CLOSED).setResolution(RESOLUTION_FIXED).setType(RuleType.BUG));
    db.issues().insert(rule1, project1, file1, i -> i.setKee("fixed2")
      .setStatus(STATUS_CLOSED).setResolution(RESOLUTION_FIXED).setType(RuleType.CODE_SMELL));

    // FALSE_POSITIVE issues (status=RESOLVED, resolution=FALSE_POSITIVE)
    db.issues().insert(rule2, project2, file2, i -> i.setKee("fp1")
      .setStatus(STATUS_RESOLVED).setResolution(RESOLUTION_FALSE_POSITIVE).setType(RuleType.BUG));

    // ACCEPTED issues (status=RESOLVED, resolution=WONT_FIX)
    db.issues().insert(rule1, projectDto, mainFile, i -> i.setKee("accepted1")
      .setStatus(STATUS_RESOLVED).setResolution(RESOLUTION_WONT_FIX).setType(RuleType.CODE_SMELL));
    db.issues().insert(rule2, project1, file1, i -> i.setKee("accepted2")
      .setStatus(STATUS_RESOLVED).setResolution(RESOLUTION_WONT_FIX).setType(RuleType.BUG));

    // Insert a security hotspot (type = 4) which should be excluded
    db.issues().insert(hotspotRule, project2, file2, i -> i.setKee("hotspot1")
      .setStatus(STATUS_REVIEWED).setResolution(null).setType(RuleType.SECURITY_HOTSPOT));

    // Insert issues on pull request branches (should be excluded)
    BranchDto prBranch = db.components().insertProjectBranch(projectData1.getProjectDto(), b -> b.setBranchType(PULL_REQUEST));
    ComponentDto prBranchComponent = db.components().getComponentDto(prBranch);
    ComponentDto prFile = db.components().insertComponent(newFileDto(prBranchComponent));
    db.issues().insert(rule1, prBranchComponent, prFile, i -> i.setKee("pr1")
      .setStatus(STATUS_OPEN).setResolution(null).setType(RuleType.CODE_SMELL));

    List<IssueCountByStatusAndResolution> result = underTest.countIssuesByStatusOnMainBranches(db.getSession());

    assertThat(result).hasSize(5);
    assertThat(result)
      .extracting(IssueCountByStatusAndResolution::getStatus, IssueCountByStatusAndResolution::getResolution, IssueCountByStatusAndResolution::getCount)
      .containsExactlyInAnyOrder(
        tuple(STATUS_OPEN, null, 2),                              // OPEN
        tuple(STATUS_CONFIRMED, null, 1),                         // CONFIRMED
        tuple(STATUS_CLOSED, RESOLUTION_FIXED, 2),                // FIXED
        tuple(STATUS_RESOLVED, RESOLUTION_FALSE_POSITIVE, 1),     // FALSE_POSITIVE
        tuple(STATUS_RESOLVED, RESOLUTION_WONT_FIX, 2)            // ACCEPTED
      );
  }

  private static ImpactDto newIssueImpact(SoftwareQuality softwareQuality, Severity severity) {
    return new ImpactDto()
      .setSoftwareQuality(softwareQuality)
      .setSeverity(severity);
  }

  /**
   * A finding as the previous version of the hotspot migration left it: converted to the rule's type and tagged.
   * {@code withMigrationStatusDiff} adds the changelog entry that migration wrote for a Reviewed hotspot it closed.
   */
  private IssueDto insertMigratedRow(RuleDto rule, ComponentDto branch, ComponentDto file, String status, @Nullable String resolution,
    String tag, boolean withMigrationStatusDiff) {
    IssueDto issue = db.issues().insert(rule, branch, file,
      i -> i.setType(rule.getEnumType()).setStatus(status).setResolution(resolution).setTags(List.of(tag)));
    if (withMigrationStatusDiff) {
      db.issues().insertFieldDiffs(issue, new FieldDiffs()
        .setIssueKey(issue.getKey())
        .setCreationDate(new Date())
        .setDiff("status", "REVIEWED", "CLOSED")
        .setDiff("tags", null, tag));
    }
    return issue;
  }

  private static RuleType randomRuleTypeExceptHotspot() {
    return RULE_TYPES_EXCEPT_HOTSPOT[RANDOM.nextInt(RULE_TYPES_EXCEPT_HOTSPOT.length)];
  }

  private void insertBranchIssue(ComponentDto branch, ComponentDto file, RuleDto rule, String id, String status,
    @Nullable String resolution, Long updateAt) {
    insertBranchIssue(branch, file, rule, id, status, resolution, "MAJOR", updateAt);
  }

  private void insertBranchIssue(ComponentDto branch, ComponentDto file, RuleDto rule, String id, String status,
    @Nullable String resolution, String severity, Long updateAt) {
    db.issues().insert(rule, branch, file, i -> i.setKee("issue" + id)
      .setStatus(status)
      .setResolution(resolution)
      .setUpdatedAt(updateAt)
      .setType(rule.getType())
      .setMessage("message")
      .setSeverity(severity)
      .setMessageFormattings(MESSAGE_FORMATTING));
  }

  private void insertBranchIssueWithManualSeverity(ComponentDto branch, ComponentDto file, RuleDto rule, String id, String status,
    Long updateAt) {
    db.issues().insert(rule, branch, file, i -> i.setKee("issue" + id)
      .setStatus(status)
      .setResolution(null)
      .setUpdatedAt(updateAt)
      .setType(randomRuleTypeExceptHotspot())
      .setMessage("message")
      .setMessageFormattings(MESSAGE_FORMATTING)
      .replaceAllImpacts(List.of(
        new ImpactDto()
          .setSoftwareQuality(MAINTAINABILITY)
          .setSeverity(HIGH)
          .setManualSeverity(true),
        new ImpactDto()
          .setSoftwareQuality(RELIABILITY)
          .setSeverity(LOW)
          .setManualSeverity(false))));
  }

  private void insertBranchIssue(ComponentDto branch, ComponentDto file, RuleDto rule, String id, String status, Long updateAt) {
    insertBranchIssue(branch, file, rule, id, status, null, "MAJOR", updateAt);
  }

  private static IssueCountDimensionKey dimensionKey(String codeScope, String severity, String issueStatus, String status, RuleType type, String ruleKey,
    Map<String, String> impacts) {
    return new IssueCountDimensionKey(null, codeScope, severity, issueStatus, status, type.getDbConstant(), ruleKey, impacts);
  }

  private int insertIssueCountDimension(IssueCountDimensionKey key) {
    String hash = key.computeHash();
    db.executeInsert("issue_count_dimensions",
      "hotspot_resolution", key.hotspotResolution(),
      "issue_code_scope", key.issueCodeScope(),
      "issue_severity", key.issueSeverity(),
      "issue_status", key.issueStatus(),
      "status", key.status(),
      "issue_type", key.issueType(),
      "rule_key", key.ruleKey(),
      "dimension_hash", hash,
      "maintainability_rating", key.maintainabilityRating(),
      "security_rating", key.securityRating(),
      "reliability_rating", key.reliabilityRating());
    return ((Number) db.selectFirst(db.getSession(),
      "select id as \"id\" from issue_count_dimensions where dimension_hash = '" + hash + "'").get("id")).intValue();
  }

  private static IssueQueryParams buildSelectByBranchQuery(ComponentDto branch, boolean resolvedOnly, Long changedSince) {
    return new IssueQueryParams(branch.uuid(), List.of("java"), List.of(), List.of(), resolvedOnly, changedSince);
  }
}
