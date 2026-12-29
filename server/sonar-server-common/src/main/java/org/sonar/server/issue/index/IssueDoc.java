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
package org.sonar.server.issue.index;

import com.google.common.collect.Maps;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import javax.annotation.CheckForNull;
import javax.annotation.Nullable;
import org.sonar.api.issue.impact.SoftwareQuality;
import org.sonar.api.rule.Severity;
import org.sonar.core.rule.RuleType;
import org.sonar.api.utils.Duration;
import org.sonar.server.es.BaseDoc;
import org.sonar.server.es.EsUtils;
import org.sonar.server.permission.index.AuthorizationDoc;
import org.sonar.server.security.SecurityStandards;
import org.sonar.server.security.SecurityStandards.VulnerabilityProbability;

import static org.sonar.server.issue.index.IssueIndexDefinition.SUB_FIELD_SEVERITY;
import static org.sonar.server.issue.index.IssueIndexDefinition.SUB_FIELD_SOFTWARE_QUALITY;
import static org.sonar.server.issue.index.IssueIndexDefinition.TYPE_ISSUE;

public class IssueDoc extends BaseDoc {

  static final Map<RuleType, Byte> RULE_TYPE_SORT_RANK;

  static {
    // Explicit stable rank values — not ordinal-based — so the sort order is
    // preserved if enum constants are ever reordered or new ones added.
    RULE_TYPE_SORT_RANK = new EnumMap<>(RuleType.class);
    RULE_TYPE_SORT_RANK.put(RuleType.CODE_SMELL, (byte) 0);
    RULE_TYPE_SORT_RANK.put(RuleType.BUG, (byte) 1);
    RULE_TYPE_SORT_RANK.put(RuleType.VULNERABILITY, (byte) 2);
    RULE_TYPE_SORT_RANK.put(RuleType.SECURITY_HOTSPOT, (byte) 3);
  }

  // Multiplier for standard-mode rank encoding: must equal the number of levels in the scale
  private static final int STANDARD_SEVERITY_LEVELS = Severity.ALL.size();

  // Explicit priority order (index 0 = most important) — not ordinal-based — so the sort order
  // is preserved if enum constants are ever reordered or new ones added.
  //
  // Severity dominates within this tier: Security/Reliability impacts are interleaved by
  // severity, with quality only breaking ties between them at the same severity (Security
  // before Reliability).
  private static final List<SoftwareQuality> SEVERITY_LED_QUALITY_ORDER = List.of(
    SoftwareQuality.SECURITY, SoftwareQuality.RELIABILITY);
  // Always ranked below every SEVERITY_LED_QUALITY_ORDER combination, regardless of its own
  // severity - e.g. an Info Reliability impact still outranks a Blocker Maintainability one.
  private static final List<SoftwareQuality> DEPRIORITIZED_QUALITY_ORDER = List.of(
    SoftwareQuality.MAINTAINABILITY);
  private static final List<org.sonar.api.issue.impact.Severity> IMPACT_SEVERITY_RANK_ORDER = List.of(
    org.sonar.api.issue.impact.Severity.BLOCKER, org.sonar.api.issue.impact.Severity.HIGH,
    org.sonar.api.issue.impact.Severity.MEDIUM, org.sonar.api.issue.impact.Severity.LOW,
    org.sonar.api.issue.impact.Severity.INFO);
  private static final int IMPACT_SEVERITY_RANK_MULTIPLIER = 1000;
  private static final int IMPACT_QUALITY_RANK_MULTIPLIER = 10;
  private static final int DEPRIORITIZED_TIER_OFFSET = 10_000;

  public IssueDoc(Map<String, Object> fields) {
    super(TYPE_ISSUE, fields);
  }

  public IssueDoc() {
    super(TYPE_ISSUE, Maps.newHashMapWithExpectedSize(32));
  }

  @Override
  public String getId() {
    return key();
  }

  public String key() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_KEY);
  }

  public String componentUuid() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_COMPONENT_UUID);
  }

  public String projectUuid() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_PROJECT_UUID);
  }

  public String branchUuid() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_BRANCH_UUID);
  }

  public boolean isMainBranch() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_IS_MAIN_BRANCH);
  }

  public String ruleUuid() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_RULE_UUID);
  }

  public IssueScope scope() {
    return IssueScope.valueOf(getField(IssueIndexDefinition.FIELD_ISSUE_SCOPE));
  }

  public String language() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_LANGUAGE);
  }

  public String severity() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_SEVERITY);
  }

  public String cleanCodeAttributeCategory() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_CLEAN_CODE_ATTRIBUTE_CATEGORY);
  }

  public Collection<Map<String, String>> impacts() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_IMPACTS);
  }

  @CheckForNull
  public Integer line() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_LINE);
  }

  public String status() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_STATUS);
  }

  @CheckForNull
  public String resolution() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_RESOLUTION);
  }

  @CheckForNull
  public String issueStatus() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_NEW_STATUS);
  }

  @CheckForNull
  public String assigneeUuid() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_ASSIGNEE_UUID);
  }

  /**
   * Functional date
   */
  public Instant creationDate() {
    return getFieldAsDate(IssueIndexDefinition.FIELD_ISSUE_FUNC_CREATED_AT);
  }

  /**
   * Functional date
   */
  public Instant updateDate() {
    return getFieldAsDate(IssueIndexDefinition.FIELD_ISSUE_FUNC_UPDATED_AT);
  }

  @CheckForNull
  public Instant closeDate() {
    return getNullableFieldAsDate(IssueIndexDefinition.FIELD_ISSUE_FUNC_CLOSED_AT);
  }

  @CheckForNull
  public String authorLogin() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_AUTHOR_LOGIN);
  }

  public RuleType type() {
    return RuleType.valueOf(getField(IssueIndexDefinition.FIELD_ISSUE_TYPE));
  }

  @CheckForNull
  public Duration effort() {
    Number effort = getNullableField(IssueIndexDefinition.FIELD_ISSUE_EFFORT);
    return (effort != null) ? Duration.create(effort.longValue()) : null;
  }

  @CheckForNull
  public String filePath() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_FILE_PATH);
  }

  @CheckForNull
  public String directoryPath() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_DIRECTORY_PATH);
  }

  public IssueDoc setKey(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_KEY, s);
    return this;
  }

  public IssueDoc setComponentUuid(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_COMPONENT_UUID, s);
    return this;
  }

  public IssueDoc setProjectUuid(String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_PROJECT_UUID, s);
    setParent(AuthorizationDoc.idOf(s));
    return this;
  }

  public IssueDoc setBranchUuid(String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_BRANCH_UUID, s);
    return this;
  }

  public IssueDoc setIsMainBranch(boolean b) {
    setField(IssueIndexDefinition.FIELD_ISSUE_IS_MAIN_BRANCH, b);
    return this;
  }

  public IssueDoc setRuleUuid(String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_RULE_UUID, s);
    return this;
  }

  public IssueDoc setScope(IssueScope s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_SCOPE, s.toString());
    return this;
  }

  public IssueDoc setLanguage(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_LANGUAGE, s);
    return this;
  }

  public IssueDoc setSeverity(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_SEVERITY, s);
    setField(IssueIndexDefinition.FIELD_ISSUE_SEVERITY_VALUE, Severity.ALL.indexOf(s));
    computeStandardSortRank();
    return this;
  }

  public IssueDoc setCleanCodeAttributeCategory(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_CLEAN_CODE_ATTRIBUTE_CATEGORY, s);
    return this;
  }

  public IssueDoc setLine(@Nullable Integer i) {
    setField(IssueIndexDefinition.FIELD_ISSUE_LINE, i);
    return this;
  }

  public IssueDoc setStatus(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_STATUS, s);
    return this;
  }

  public IssueDoc setResolution(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_RESOLUTION, s);
    return this;
  }

  public IssueDoc setIssueStatus(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_NEW_STATUS, s);
    return this;
  }

  public IssueDoc setAssigneeUuid(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_ASSIGNEE_UUID, s);
    return this;
  }

  public IssueDoc setFuncUpdateDate(@Nullable Long epochMillis) {
    setField(IssueIndexDefinition.FIELD_ISSUE_FUNC_UPDATED_AT, toEsDate(epochMillis));
    return this;
  }

  public IssueDoc setFuncCreationDate(@Nullable Long epochMillis) {
    setField(IssueIndexDefinition.FIELD_ISSUE_FUNC_CREATED_AT, toEsDate(epochMillis));
    return this;
  }

  public IssueDoc setFuncCloseDate(@Nullable Long epochMillis) {
    setField(IssueIndexDefinition.FIELD_ISSUE_FUNC_CLOSED_AT, toEsDate(epochMillis));
    return this;
  }

  public IssueDoc setAuthorLogin(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_AUTHOR_LOGIN, s);
    return this;
  }

  public IssueDoc setEffort(@Nullable Long l) {
    setField(IssueIndexDefinition.FIELD_ISSUE_EFFORT, l);
    return this;
  }

  public IssueDoc setFilePath(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_FILE_PATH, s);
    return this;
  }

  public IssueDoc setDirectoryPath(@Nullable String s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_DIRECTORY_PATH, s);
    return this;
  }

  @CheckForNull
  public Collection<String> getTags() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_TAGS);
  }

  public IssueDoc setTags(@Nullable Collection<String> tags) {
    setField(IssueIndexDefinition.FIELD_ISSUE_TAGS, tags);
    return this;
  }

  public IssueDoc setType(RuleType type) {
    setField(IssueIndexDefinition.FIELD_ISSUE_TYPE, type.toString());
    computeStandardSortRank();
    return this;
  }

  public IssueDoc setImpacts(Map<SoftwareQuality, org.sonar.api.issue.impact.Severity> impacts) {
    List<Map<String, String>> convertedMap = impacts
      .entrySet()
      .stream()
      .map(entry -> Map.of(
        SUB_FIELD_SOFTWARE_QUALITY, entry.getKey().name(),
        SUB_FIELD_SEVERITY, entry.getValue().name()))
      .toList();
    setField(IssueIndexDefinition.FIELD_ISSUE_IMPACTS, convertedMap);
    computeImpactRank(impacts);
    return this;
  }

  private void computeStandardSortRank() {
    String typeName = (String) fields.get(IssueIndexDefinition.FIELD_ISSUE_TYPE);
    Integer severityValue = (Integer) fields.get(IssueIndexDefinition.FIELD_ISSUE_SEVERITY_VALUE);
    if (typeName != null && severityValue != null && severityValue >= 0) {
      Byte typeRank = RULE_TYPE_SORT_RANK.get(RuleType.valueOf(typeName));
      Objects.requireNonNull(typeRank, "No sort rank defined for rule type: " + typeName);
      setField(IssueIndexDefinition.FIELD_ISSUE_STANDARD_SORT_RANK, (byte) (typeRank * STANDARD_SEVERITY_LEVELS + severityValue));
    } else {
      setField(IssueIndexDefinition.FIELD_ISSUE_STANDARD_SORT_RANK, null);
    }
  }

  /**
   * Two tiers: Security/Reliability impacts are ranked by severity first, quality second
   * ({@link #SEVERITY_LED_QUALITY_ORDER}), then every Maintainability impact
   * ({@link #DEPRIORITIZED_QUALITY_ORDER}) - pushed past {@link #DEPRIORITIZED_TIER_OFFSET}, which
   * is wider than the severity-led tier's own max rank so no combination of severity and quality
   * in that tier can cross into it. Within each tier, the severity multiplier is wider than the
   * quality multiplier's range so quality can only break ties at the same severity, never
   * override it.
   */
  private void computeImpactRank(Map<SoftwareQuality, org.sonar.api.issue.impact.Severity> impacts) {
    OptionalInt minRank = impacts.entrySet().stream()
      .filter(e -> IMPACT_SEVERITY_RANK_ORDER.contains(e.getValue())
        && (SEVERITY_LED_QUALITY_ORDER.contains(e.getKey()) || DEPRIORITIZED_QUALITY_ORDER.contains(e.getKey())))
      .mapToInt(e -> computeImpactRank(e.getKey(), e.getValue()))
      .min();
    setField(IssueIndexDefinition.FIELD_ISSUE_IMPACT_RANK, minRank.isPresent() ? minRank.getAsInt() : null);
  }

  private static int computeImpactRank(SoftwareQuality quality, org.sonar.api.issue.impact.Severity severity) {
    int severityIndex = IMPACT_SEVERITY_RANK_ORDER.indexOf(severity);
    int severityLedIndex = SEVERITY_LED_QUALITY_ORDER.indexOf(quality);
    if (severityLedIndex >= 0) {
      return severityIndex * IMPACT_SEVERITY_RANK_MULTIPLIER + (severityLedIndex + 1) * IMPACT_QUALITY_RANK_MULTIPLIER;
    }
    int deprioritizedIndex = DEPRIORITIZED_QUALITY_ORDER.indexOf(quality);
    return DEPRIORITIZED_TIER_OFFSET + severityIndex * IMPACT_SEVERITY_RANK_MULTIPLIER + (deprioritizedIndex + 1) * IMPACT_QUALITY_RANK_MULTIPLIER;
  }

  @CheckForNull
  public Collection<String> getPciDss32() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_PCI_DSS_32);
  }

  public IssueDoc setPciDss32(@Nullable Collection<String> o) {
    setField(IssueIndexDefinition.FIELD_ISSUE_PCI_DSS_32, o);
    return this;
  }

  public IssueDoc setPciDss40(@Nullable Collection<String> o) {
    setField(IssueIndexDefinition.FIELD_ISSUE_PCI_DSS_40, o);
    return this;
  }

  @CheckForNull
  public Collection<String> getPciDss40() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_PCI_DSS_40);
  }

  public IssueDoc setOwaspAsvs40(@Nullable Collection<String> o) {
    setField(IssueIndexDefinition.FIELD_ISSUE_OWASP_ASVS_40, o);
    return this;
  }

  @CheckForNull
  public Collection<String> getOwaspAsvs40() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_OWASP_ASVS_40);
  }

  @CheckForNull
  public Collection<String> getOwaspMobileTop10For2024() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_OWASP_MOBILE_TOP_10_2024);
  }

  public IssueDoc setOwaspMobileTop10For2024(@Nullable Collection<String> o) {
    setField(IssueIndexDefinition.FIELD_ISSUE_OWASP_MOBILE_TOP_10_2024, o);
    return this;
  }

  @CheckForNull
  public Collection<String> getOwaspTop10() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_OWASP_TOP_10);
  }

  public IssueDoc setOwaspTop10(@Nullable Collection<String> o) {
    setField(IssueIndexDefinition.FIELD_ISSUE_OWASP_TOP_10, o);
    return this;
  }

  @CheckForNull
  public Collection<String> getOwaspTop10For2021() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_OWASP_TOP_10_2021);
  }

  public IssueDoc setOwaspTop10For2021(@Nullable Collection<String> o) {
    setField(IssueIndexDefinition.FIELD_ISSUE_OWASP_TOP_10_2021, o);
    return this;
  }

  @CheckForNull
  public Collection<String> getStigAsdV5R3() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_STIG_ASD_V5R3);
  }

  public IssueDoc setStigAsdV5R3(@Nullable Collection<String> o) {
    setField(IssueIndexDefinition.FIELD_ISSUE_STIG_ASD_V5R3, o);
    return this;
  }

  @CheckForNull
  public Collection<String> getCasa() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_CASA);
  }

  public IssueDoc setCasa(@Nullable Collection<String> o) {
    setField(IssueIndexDefinition.FIELD_ISSUE_CASA, o);
    return this;
  }

  @CheckForNull
  public Collection<String> getSansTop25() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_SANS_TOP_25);
  }

  public IssueDoc setSansTop25(@Nullable Collection<String> s) {
    setField(IssueIndexDefinition.FIELD_ISSUE_SANS_TOP_25, s);
    return this;
  }

  @CheckForNull
  public Collection<String> getCwe() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_CWE);
  }

  public IssueDoc setCwe(@Nullable Collection<String> c) {
    setField(IssueIndexDefinition.FIELD_ISSUE_CWE, c);
    return this;
  }

  @CheckForNull
  public SecurityStandards.SQCategory getSonarSourceSecurityCategory() {
    String key = getNullableField(IssueIndexDefinition.FIELD_ISSUE_SQ_SECURITY_CATEGORY);
    return SecurityStandards.SQCategory.fromKey(key).orElse(null);
  }

  public IssueDoc setSonarSourceSecurityCategory(@Nullable SecurityStandards.SQCategory c) {
    setField(IssueIndexDefinition.FIELD_ISSUE_SQ_SECURITY_CATEGORY, c == null ? null : c.getKey());
    return this;
  }

  @CheckForNull
  public VulnerabilityProbability getVulnerabilityProbability() {
    Integer score = getNullableField(IssueIndexDefinition.FIELD_ISSUE_VULNERABILITY_PROBABILITY);
    return VulnerabilityProbability.byScore(score).orElse(null);
  }

  public IssueDoc setVulnerabilityProbability(@Nullable VulnerabilityProbability v) {
    setField(IssueIndexDefinition.FIELD_ISSUE_VULNERABILITY_PROBABILITY, v == null ? null : v.getScore());
    return this;
  }

  public boolean isNewCodeReference() {
    return getField(IssueIndexDefinition.FIELD_ISSUE_NEW_CODE_REFERENCE);
  }

  public IssueDoc setIsNewCodeReference(boolean b) {
    setField(IssueIndexDefinition.FIELD_ISSUE_NEW_CODE_REFERENCE, b);
    return this;
  }

  @CheckForNull
  public Collection<String> getCodeVariants() {
    return getNullableField(IssueIndexDefinition.FIELD_ISSUE_CODE_VARIANTS);
  }

  public IssueDoc setCodeVariants(@Nullable Collection<String> codeVariants) {
    setField(IssueIndexDefinition.FIELD_ISSUE_CODE_VARIANTS, codeVariants);
    return this;
  }

  public boolean isPrioritizedRule() {
    return getField(IssueIndexDefinition.FIELD_PRIORITIZED_RULE);
  }

  public IssueDoc setPrioritizedRule(boolean prioritizedRule) {
    setField(IssueIndexDefinition.FIELD_PRIORITIZED_RULE, prioritizedRule);
    return this;
  }

  public String getLinkedTicketStatus() {
    return getField(IssueIndexDefinition.FIELD_LINKED_TICKET_STATUS);
  }

  public IssueDoc setLinkedTicketStatus(String linkedTicketStatus) {
    setField(IssueIndexDefinition.FIELD_LINKED_TICKET_STATUS, linkedTicketStatus);
    return this;
  }

  public boolean isFromSonarQubeUpdate() {
    return getField(IssueIndexDefinition.FIELD_FROM_SONAR_QUBE_UPDATE);
  }

  public IssueDoc setFromSonarQubeUpdate(boolean fromSonarQubeUpdate) {
    setField(IssueIndexDefinition.FIELD_FROM_SONAR_QUBE_UPDATE, fromSonarQubeUpdate);
    return this;
  }

  @CheckForNull
  private static String toEsDate(@Nullable Long epochMillis) {
    return epochMillis == null ? null : EsUtils.formatDateTime(Instant.ofEpochMilli(epochMillis));
  }
}
