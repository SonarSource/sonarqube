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
package org.sonar.server.issue;

import com.google.common.base.Joiner;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import org.sonar.api.ce.ComputeEngineSide;
import org.sonar.api.issue.IssueStatus;
import org.sonar.api.issue.impact.Severity;
import org.sonar.api.issue.impact.SoftwareQuality;
import org.sonar.api.rules.CleanCodeAttribute;
import org.sonar.api.server.ServerSide;
import org.sonar.api.server.rule.RuleTagFormat;
import org.sonar.api.utils.Duration;
import org.sonar.core.issue.DefaultImpact;
import org.sonar.core.issue.DefaultIssue;
import org.sonar.core.issue.DefaultIssueComment;
import org.sonar.core.issue.IssueChangeContext;
import org.sonar.core.rule.ImpactSeverityMapper;
import org.sonar.core.rule.RuleType;
import org.sonar.db.protobuf.DbIssues;
import org.sonar.db.user.UserDto;
import org.sonar.db.user.UserIdDto;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.base.Strings.isNullOrEmpty;
import static java.util.Objects.requireNonNull;
import static org.sonar.api.server.rule.internal.ImpactMapper.convertToSoftwareQuality;
import static org.sonar.api.utils.DateUtils.longToDate;
import static org.sonar.core.rule.RuleTypeMapper.toApiRuleType;

/**
 * Updates issue fields and chooses if changes must be kept in history.
 */
@ServerSide
@ComputeEngineSide
public class IssueFieldsSetter {

  public static final String UNUSED = "";
  public static final String SEVERITY = "severity";
  public static final String TYPE = "type";
  public static final String CLEAN_CODE_ATTRIBUTE = "cleanCodeAttribute";
  public static final String ASSIGNEE = "assignee";

  /**
   * @deprecated use {@link IssueFieldsSetter#ISSUE_STATUS} instead
   */
  @Deprecated(since = "10.4")
  public static final String RESOLUTION = "resolution";
  /**
   * @deprecated use {@link IssueFieldsSetter#ISSUE_STATUS} instead
   */
  @Deprecated(since = "10.4")
  public static final String STATUS = "status";
  public static final String ISSUE_STATUS = "issueStatus";
  public static final String AUTHOR = "author";
  public static final String FILE = "file";
  public static final String FROM_BRANCH = "from_branch";

  /**
   * It should be renamed to 'effort', but it hasn't been done to prevent a massive update in database
   */
  public static final String TECHNICAL_DEBT = "technicalDebt";
  public static final String LINE = "line";
  public static final String TAGS = "tags";
  public static final String CODE_VARIANTS = "code_variants";
  public static final String IMPACT_SEVERITY = "impactSeverity";
  public static final String ISSUE_RESOLUTION_TAG = "issue-resolution";

  private static final Joiner CHANGELOG_LIST_JOINER = Joiner.on(" ").skipNulls();

  // Comparators used to canonicalize flow/location order before comparison.
  // The scanner may emit semantically identical flows in different order between analyses;
  // without canonicalization this would falsely set locationsChanged=true and reopen resolved issues.
  private static final Comparator<DbIssues.Location> LOCATION_COMPARATOR_BY_HASH =
    Comparator.comparing(DbIssues.Location::getComponentId)
      .thenComparing(DbIssues.Location::getChecksum)
      .thenComparing(DbIssues.Location::getMsg);

  private static final Comparator<DbIssues.Location> LOCATION_COMPARATOR_BY_RANGE =
    Comparator.comparing(DbIssues.Location::getComponentId)
      .thenComparing(l -> l.getTextRange().getStartLine())
      .thenComparing(l -> l.getTextRange().getStartOffset())
      .thenComparing(l -> l.getTextRange().getEndLine())
      .thenComparing(l -> l.getTextRange().getEndOffset())
      .thenComparing(DbIssues.Location::getMsg);

  public boolean setType(DefaultIssue issue, RuleType type, IssueChangeContext context) {
    if (!Objects.equals(type, issue.type())) {
      issue.setFieldChange(context, TYPE, issue.type(), type);
      issue.setType(type);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      return true;
    }
    return false;
  }

  public boolean setSeverity(DefaultIssue issue, String severity, IssueChangeContext context) {
    checkState(!issue.manualSeverity(), "Severity can't be changed");
    if (!Objects.equals(severity, issue.severity())) {
      issue.setFieldChange(context, SEVERITY, issue.severity(), severity);
      issue.setSeverity(severity);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      return true;
    }
    return false;
  }

  public boolean setPastSeverity(DefaultIssue issue, @Nullable String previousSeverity, IssueChangeContext context) {
    String currentSeverity = issue.severity();
    issue.setSeverity(previousSeverity);
    return setSeverity(issue, currentSeverity, context);
  }

  /**
   * @return true if the 'severity' or 'manualSeverity' flag has been changed, else return false
   */
  public boolean setManualSeverity(DefaultIssue issue, String severity, IssueChangeContext context) {
    if (!issue.manualSeverity() || !Objects.equals(severity, issue.severity())) {
      issue.setFieldChange(context, SEVERITY, issue.severity(), severity);
      issue.setSeverity(severity);
      issue.setManualSeverity(true);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      issue.setSendNotifications(true);
      return true;
    }
    return false;
  }

  /**
   * @return true if the 'severity' or 'manualSeverity' flag of the Impact has been changed, else return false
   */
  public boolean setImpactManualSeverity(DefaultIssue issue, SoftwareQuality softwareQuality, Severity severity,
    IssueChangeContext context) {
    Map<SoftwareQuality, Severity> oldImpacts = issue.impacts();
    if ((oldImpacts.containsKey(softwareQuality)
      && (!Objects.equals(oldImpacts.get(softwareQuality), severity) || !hasManualSeverity(issue, softwareQuality)))) {
      issue.addImpact(softwareQuality, severity, true);
      issue.setFieldChange(context, IMPACT_SEVERITY,
        softwareQuality + ":" + oldImpacts.get(softwareQuality),
        softwareQuality + ":" + severity);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      issue.setSendNotifications(true);
      return true;
    }
    return false;
  }

  private static boolean hasManualSeverity(DefaultIssue issue, SoftwareQuality softwareQuality) {
    return issue.getImpacts().stream().filter(i -> i.softwareQuality().equals(softwareQuality)).anyMatch(DefaultImpact::manualSeverity);
  }

  public boolean assign(DefaultIssue issue, @Nullable UserDto user, IssueChangeContext context) {
    String assigneeUuid = user != null ? user.getUuid() : null;
    if (!Objects.equals(assigneeUuid, issue.assignee())) {
      String newAssigneeName = user == null ? null : user.getName();
      issue.setFieldChange(context, ASSIGNEE, UNUSED, newAssigneeName);
      issue.setAssigneeUuid(user != null ? user.getUuid() : null);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      issue.setSendNotifications(true);
      return true;
    }
    return false;
  }

  /**
   * Used to set the assignee when it was null
   */
  public boolean setNewAssignee(DefaultIssue issue, @Nullable UserIdDto userId, IssueChangeContext context) {
    if (userId == null) {
      return false;
    }
    checkState(issue.assignee() == null, "It's not possible to update the assignee with this method, please use assign()");
    issue.setFieldChange(context, ASSIGNEE, UNUSED, userId.getUuid());
    issue.setAssigneeUuid(userId.getUuid());
    issue.setAssigneeLogin(userId.getLogin());
    issue.setUpdateDate(context.date());
    issue.setChanged(true);
    issue.setSendNotifications(true);
    return true;
  }

  public boolean unsetLine(DefaultIssue issue, IssueChangeContext context) {
    Integer currentValue = issue.line();
    if (currentValue != null) {
      issue.setFieldChange(context, LINE, currentValue, "");
      issue.setLine(null);
      issue.setChanged(true);
      return true;
    }
    return false;
  }

  public boolean setPastLine(DefaultIssue issue, @Nullable Integer previousLine) {
    Integer currentLine = issue.line();
    issue.setLine(previousLine);
    if (!Objects.equals(currentLine, previousLine)) {
      issue.setLine(currentLine);
      issue.setChanged(true);
      return true;
    }
    return false;
  }

  public boolean setRuleDescriptionContextKey(DefaultIssue issue, @Nullable String previousContextKey) {
    String currentContextKey = issue.getRuleDescriptionContextKey().orElse(null);
    issue.setRuleDescriptionContextKey(previousContextKey);
    if (!Objects.equals(currentContextKey, previousContextKey)) {
      issue.setRuleDescriptionContextKey(currentContextKey);
      issue.setChanged(true);
      return true;
    }
    return false;
  }

  /**
   * New value will be set if the locations are different when comparing by hashes or text ranges (positions). If either is true, we mark the issue as changed,
   * to correctly display new locations. However, we only flag that the locations have changed in case of difference in hashes.
   * For example, the setLocationsChanged flag will be false in case of issue locations shift due to unrelated new line in the file.
   *
   * @see LocationHashesService
   */
  public boolean setLocations(DefaultIssue issue, @Nullable Object locations) {
    if (!locationsEqualsBasedOnLineHashes(locations, issue.getLocations())) {
      issue.setLocations(locations);
      issue.setChanged(true);
      issue.setLocationsChanged(true);
      return true;
    } else if (!locationsEqualsIgnoreHashes(locations, issue.getLocations())) {
      // update the locations for correct display
      issue.setLocations(locations);
      issue.setChanged(true);
      // do not set locationsChanged flag as the location contents have not changed
      return true;
    }
    return false;
  }

  private static boolean locationsEqualsIgnoreHashes(@Nullable Object l1, @Nullable DbIssues.Locations l2) {
    if (l1 == null && l2 == null) {
      return true;
    }
    if (l2 == null || !(l1 instanceof DbIssues.Locations l1c)) {
      return false;
    }
    if (!Objects.equals(l1c.getTextRange(), l2.getTextRange())) {
      return false;
    }
    return flowsEqual(l1c.getFlowList(), l2.getFlowList(), LOCATION_COMPARATOR_BY_RANGE, IssueFieldsSetter::locationEqualsIgnoreHashes);
  }

  private static boolean locationsEqualsBasedOnLineHashes(@Nullable Object l1, @Nullable DbIssues.Locations l2) {
    if (l1 == null && l2 == null) {
      return true;
    }
    if (l2 == null || !(l1 instanceof DbIssues.Locations l1c)) {
      return false;
    }
    if (!Objects.equals(l1c.getChecksum(), l2.getChecksum())) {
      return false;
    }
    return flowsEqual(l1c.getFlowList(), l2.getFlowList(), LOCATION_COMPARATOR_BY_HASH, IssueFieldsSetter::locationEqualsBasedOnHashes);
  }

  /**
   * Order-insensitive comparison of two flow lists. Flows and locations within each flow are sorted
   * into a canonical order before being compared pairwise with the provided equality predicate.
   */
  private static boolean flowsEqual(
    List<DbIssues.Flow> flows1,
    List<DbIssues.Flow> flows2,
    Comparator<DbIssues.Location> locationComparator,
    BiPredicate<DbIssues.Location, DbIssues.Location> locationEquals) {
    if (flows1.size() != flows2.size()) {
      return false;
    }
    List<List<DbIssues.Location>> sorted1 = sortedFlowLocations(flows1, locationComparator);
    List<List<DbIssues.Location>> sorted2 = sortedFlowLocations(flows2, locationComparator);
    for (int i = 0; i < sorted1.size(); i++) {
      List<DbIssues.Location> locs1 = sorted1.get(i);
      List<DbIssues.Location> locs2 = sorted2.get(i);
      if (locs1.size() != locs2.size()) {
        return false;
      }
      for (int j = 0; j < locs1.size(); j++) {
        if (!locationEquals.test(locs1.get(j), locs2.get(j))) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Produces a canonical representation: sorts flows lexicographically by their location lists,
   * so that flow-level comparison is order-independent. Location order within each flow is preserved
   * because it is semantically meaningful (e.g. source -> intermediate -> sink in taint flows).
   */
  private static List<List<DbIssues.Location>> sortedFlowLocations(List<DbIssues.Flow> flows, Comparator<DbIssues.Location> locationComparator) {
    // Lexicographic comparator for flows: first by size, then element-by-element
    Comparator<List<DbIssues.Location>> listComparator = (list1, list2) -> {
      int sizeCompare = Integer.compare(list1.size(), list2.size());
      if (sizeCompare != 0) {
        return sizeCompare;
      }
      for (int i = 0; i < list1.size(); i++) {
        int c = locationComparator.compare(list1.get(i), list2.get(i));
        if (c != 0) {
          return c;
        }
      }
      return 0;
    };
    return flows.stream()
      .map(DbIssues.Flow::getLocationList)
      .sorted(listComparator)
      .toList();
  }

  private static boolean locationEqualsIgnoreHashes(DbIssues.Location l1, DbIssues.Location l2) {
    return Objects.equals(l1.getComponentId(), l2.getComponentId()) && Objects.equals(l1.getTextRange(), l2.getTextRange()) && Objects.equals(l1.getMsg(), l2.getMsg());
  }

  private static boolean locationEqualsBasedOnHashes(DbIssues.Location l1, DbIssues.Location l2) {
    return Objects.equals(l1.getComponentId(), l2.getComponentId()) && Objects.equals(l1.getChecksum(), l2.getChecksum()) && Objects.equals(l1.getMsg(), l2.getMsg());
  }

  public boolean setPastLocations(DefaultIssue issue, @Nullable Object previousLocations) {
    Object currentLocations = issue.getLocations();
    issue.setLocations(previousLocations);
    return setLocations(issue, currentLocations);
  }

  public boolean setResolution(DefaultIssue issue, @Nullable String resolution, IssueChangeContext context) {
    if (!Objects.equals(resolution, issue.resolution())) {
      issue.setFieldChange(context, RESOLUTION, issue.resolution(), resolution);
      issue.setResolution(resolution);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      issue.setSendNotifications(true);
      return true;
    }
    return false;
  }

  public boolean setIssueStatus(DefaultIssue issue, @Nullable IssueStatus previousIssueStatus, @Nullable IssueStatus newIssueStatus, IssueChangeContext context) {
    if (!Objects.equals(newIssueStatus, previousIssueStatus)) {
      // Currently, issue status is not persisted in database, but is considered as an issue change
      issue.setFieldChange(context, ISSUE_STATUS, previousIssueStatus, issue.issueStatus());
      return true;
    }
    return false;
  }

  public boolean setStatus(DefaultIssue issue, String status, IssueChangeContext context) {
    if (!Objects.equals(status, issue.status())) {
      issue.setFieldChange(context, STATUS, issue.status(), status);
      issue.setStatus(status);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      issue.setSendNotifications(true);
      return true;
    }
    return false;
  }

  public boolean setAuthorLogin(DefaultIssue issue, @Nullable String authorLogin, IssueChangeContext context) {
    if (!Objects.equals(authorLogin, issue.authorLogin())) {
      issue.setFieldChange(context, AUTHOR, issue.authorLogin(), authorLogin);
      issue.setAuthorLogin(authorLogin);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      // do not send notifications to prevent spam when installing the developer cockpit plugin
      return true;
    }
    return false;
  }

  /**
   * Used to set the author when it was null
   */
  public boolean setNewAuthor(DefaultIssue issue, @Nullable String newAuthorLogin, IssueChangeContext context) {
    if (isNullOrEmpty(newAuthorLogin)) {
      return false;
    }
    checkState(issue.authorLogin() == null, "It's not possible to update the author with this method, please use setAuthorLogin()");
    issue.setFieldChange(context, AUTHOR, null, newAuthorLogin);
    issue.setAuthorLogin(newAuthorLogin);
    issue.setUpdateDate(context.date());
    issue.setChanged(true);
    // do not send notifications to prevent spam when installing the developer cockpit plugin
    return true;
  }

  public boolean setMessage(DefaultIssue issue, @Nullable String s, IssueChangeContext context) {
    if (!Objects.equals(s, issue.message())) {
      issue.setMessage(s);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      return true;
    }
    return false;
  }

  public boolean setMessageFormattings(DefaultIssue issue, @Nullable Object issueMessageFormattings, IssueChangeContext context) {
    if (!messageFormattingsEqualsIgnoreHashes(issueMessageFormattings, issue.getMessageFormattings())) {
      issue.setMessageFormattings(issueMessageFormattings);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      return true;
    }
    return false;
  }

  private static boolean messageFormattingsEqualsIgnoreHashes(@Nullable Object l1, @Nullable DbIssues.MessageFormattings l2) {
    if (l1 == null && l2 == null) {
      return true;
    }

    if (l2 == null || !(l1 instanceof DbIssues.MessageFormattings)) {
      return false;
    }

    DbIssues.MessageFormattings l1c = (DbIssues.MessageFormattings) l1;

    if (!Objects.equals(l1c.getMessageFormattingCount(), l2.getMessageFormattingCount())) {
      return false;
    }

    for (int i = 0; i < l1c.getMessageFormattingCount(); i++) {
      if (l1c.getMessageFormatting(i).getStart() != l2.getMessageFormatting(i).getStart()
        || l1c.getMessageFormatting(i).getEnd() != l2.getMessageFormatting(i).getEnd()
        || l1c.getMessageFormatting(i).getType() != l2.getMessageFormatting(i).getType()) {
        return false;
      }
    }
    return true;
  }

  public boolean setPastMessage(DefaultIssue issue, @Nullable String previousMessage, @Nullable Object previousMessageFormattings, IssueChangeContext context) {
    String currentMessage = issue.message();
    DbIssues.MessageFormattings currentMessageFormattings = issue.getMessageFormattings();
    issue.setMessage(previousMessage);
    issue.setMessageFormattings(previousMessageFormattings);
    boolean changed = setMessage(issue, currentMessage, context);
    return setMessageFormattings(issue, currentMessageFormattings, context) || changed;
  }

  public void addComment(DefaultIssue issue, String text, IssueChangeContext context) {
    issue.addComment(DefaultIssueComment.create(issue.key(), context.userUuid(), text));
    issue.setUpdateDate(context.date());
    issue.setChanged(true);
  }

  public void setPrioritizedRule(DefaultIssue issue, boolean prioritizedRule, IssueChangeContext context) {
    if (!Objects.equals(prioritizedRule, issue.isPrioritizedRule())) {
      issue.setPrioritizedRule(prioritizedRule);
      if (!issue.isNew()) {
        issue.setUpdateDate(context.date());
        issue.setChanged(true);
      }
    }
  }

  public void setCloseDate(DefaultIssue issue, @Nullable Instant d, IssueChangeContext context) {
    if (relevantDateDifference(d, issue.closeDate() == null ? null : issue.closeDate().toInstant())) {
      issue.setCloseDate(longToDate(toEpochMillis(d)));
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
    }
  }

  public void unsetDeferralDate(DefaultIssue issue, IssueChangeContext context) {
    if (issue.deferralDate() != null) {
      issue.setDeferralDate(null);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
    }
  }

  public void setCreationDate(DefaultIssue issue, Instant d, IssueChangeContext context) {
    if (relevantDateDifference(d, issue.creationDate() == null ? null : issue.creationDate().toInstant())) {
      issue.setCreationDate(requireNonNull(longToDate(d.toEpochMilli())));
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
    }
  }

  public boolean setGap(DefaultIssue issue, @Nullable Double d, IssueChangeContext context) {
    if (!Objects.equals(d, issue.gap())) {
      issue.setGap(d);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      // Do not send notifications to prevent spam when installing the SQALE plugin,
      // and do not complete the changelog (for the moment)
      return true;
    }
    return false;
  }

  public boolean setPastGap(DefaultIssue issue, @Nullable Double previousGap, IssueChangeContext context) {
    Double currentGap = issue.gap();
    issue.setGap(previousGap);
    return setGap(issue, currentGap, context);
  }

  public boolean setEffort(DefaultIssue issue, @Nullable Duration value, IssueChangeContext context) {
    Duration oldValue = issue.effort();
    if (!Objects.equals(value, oldValue)) {
      issue.setEffort(value);
      issue.setFieldChange(context, TECHNICAL_DEBT, oldValue != null ? oldValue.toMinutes() : null, value != null ? value.toMinutes() : null);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      return true;
    }
    return false;
  }

  public boolean setPastEffort(DefaultIssue issue, @Nullable Duration previousEffort, IssueChangeContext context) {
    Duration currentEffort = issue.effort();
    issue.setEffort(previousEffort);
    return setEffort(issue, currentEffort, context);
  }

  public boolean setTags(DefaultIssue issue, Collection<String> tags, IssueChangeContext context) {
    Set<String> newTags = RuleTagFormat.validate(tags);

    Set<String> oldTags = new HashSet<>(issue.tags());
    if (!oldTags.equals(newTags)) {
      issue.setFieldChange(context, TAGS,
        oldTags.isEmpty() ? null : CHANGELOG_LIST_JOINER.join(oldTags),
        newTags.isEmpty() ? null : CHANGELOG_LIST_JOINER.join(newTags));
      issue.setTags(newTags);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      issue.setSendNotifications(true);
      return true;
    }
    return false;
  }

  public boolean setInternalTags(DefaultIssue issue, Set<String> currentInternalTags, IssueChangeContext context) {
    Set<String> newInternalTags = issue.internalTags().stream()
      .map(String::trim)
      .filter(s -> !s.isEmpty())
      .collect(Collectors.toCollection(HashSet::new));

    boolean changed = false;
    if (!currentInternalTags.equals(newInternalTags)) {
      issue.setInternalTags(newInternalTags);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      changed = true;
    }

    // Preserve CE-managed internal tags from the base issue
    if (currentInternalTags.contains(ISSUE_RESOLUTION_TAG) && !issue.internalTags().contains(ISSUE_RESOLUTION_TAG)) {
      Set<String> tags = new HashSet<>(issue.internalTags());
      tags.add(ISSUE_RESOLUTION_TAG);
      issue.setInternalTags(tags);
    }

    return changed;
  }

  public boolean setCodeVariants(DefaultIssue issue, Set<String> currentCodeVariants, IssueChangeContext context) {
    Set<String> newCodeVariants = getNewCodeVariants(issue);
    if (!currentCodeVariants.equals(newCodeVariants)) {
      issue.setFieldChange(context, CODE_VARIANTS,
        currentCodeVariants.isEmpty() ? null : CHANGELOG_LIST_JOINER.join(currentCodeVariants),
        newCodeVariants.isEmpty() ? null : CHANGELOG_LIST_JOINER.join(newCodeVariants));
      issue.setCodeVariants(newCodeVariants);
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      issue.setSendNotifications(true);
      return true;
    }
    return false;
  }

  public boolean setImpacts(DefaultIssue issue, Set<DefaultImpact> previousImpacts, IssueChangeContext context) {
    previousImpacts
      .stream().filter(DefaultImpact::manualSeverity)
      .forEach(i -> issue.addImpact(i.softwareQuality(), i.severity(), true));

    // If the severity of the issue is manually set but not the impact, we need to update the impacts with the same severity.
    // This happens for user migrating from lower than 10.8 and having already customized the rule severity
    if (issue.manualSeverity()
      && issue.severity() != null
      && issue.type() != RuleType.SECURITY_HOTSPOT
      && issue.getImpacts().stream().noneMatch(DefaultImpact::manualSeverity)) {
      issue.getImpacts()
        .stream()
        .filter(i -> convertToSoftwareQuality(toApiRuleType(issue.type())).equals(i.softwareQuality()))
        .forEach(i -> {
          Severity newSeverity = ImpactSeverityMapper.mapImpactSeverity(issue.severity());
          issue.addImpact(i.softwareQuality(), newSeverity, true);
          issue.setFieldChange(context, IMPACT_SEVERITY,
            i.softwareQuality() + ":" + i.severity(),
            i.softwareQuality() + ":" + newSeverity);
        });
    }

    if (!previousImpacts.equals(issue.getImpacts())) {
      issue.setUpdateDate(context.date());
      issue.setChanged(true);
      return true;
    }

    return false;
  }

  public boolean setCleanCodeAttribute(DefaultIssue raw, @Nullable CleanCodeAttribute previousCleanCodeAttribute, IssueChangeContext changeContext) {
    CleanCodeAttribute newCleanCodeAttribute = requireNonNull(raw.getCleanCodeAttribute());
    if (Objects.equals(previousCleanCodeAttribute, newCleanCodeAttribute)) {
      return false;
    }
    raw.setFieldChange(changeContext, CLEAN_CODE_ATTRIBUTE, previousCleanCodeAttribute, newCleanCodeAttribute.name());
    raw.setCleanCodeAttribute(newCleanCodeAttribute);
    raw.setUpdateDate(changeContext.date());
    raw.setChanged(true);
    return true;

  }

  private static Set<String> getNewCodeVariants(DefaultIssue issue) {
    Set<String> issueCodeVariants = issue.codeVariants();
    if (issueCodeVariants == null) {
      return Set.of();
    }
    return issueCodeVariants.stream()
      .map(String::trim)
      .filter(s -> !s.isEmpty())
      .collect(Collectors.toSet());
  }

  public void setIssueComponent(DefaultIssue issue, String newComponentUuid, String newComponentKey, Instant updateDate) {
    if (!Objects.equals(newComponentUuid, issue.componentUuid())) {
      issue.setComponentUuid(newComponentUuid);
      issue.setUpdateDate(longToDate(updateDate.toEpochMilli()));
      issue.setChanged(true);
    }

    // other fields (such as module, modulePath, componentKey) are read-only and set/reset for consistency only
    issue.setComponentKey(newComponentKey);
  }

  private static boolean relevantDateDifference(@Nullable Instant left, @Nullable Instant right) {
    return !Objects.equals(truncateToSeconds(left), truncateToSeconds(right));
  }

  @Nullable
  private static Instant truncateToSeconds(@Nullable Instant instant) {
    if (instant == null) {
      return null;
    }
    return instant.truncatedTo(ChronoUnit.SECONDS);
  }

  @Nullable
  private static Long toEpochMillis(@Nullable Instant instant) {
    if (instant == null) {
      return null;
    }
    return instant.toEpochMilli();
  }
}
