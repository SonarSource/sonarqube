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

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.annotation.Nullable;
import org.sonar.api.issue.impact.SoftwareQuality;
import org.sonar.api.rule.RuleKey;
import org.sonar.core.issue.DefaultIssue;
import org.sonar.db.component.BranchDto;
import org.sonar.db.issue.IssueDto;
import org.sonar.db.rule.SeverityUtil;
import org.sonarsource.compliancereports.ingestion.IssueIngestionService;

import static java.util.stream.Collectors.groupingBy;
import static org.sonar.api.issue.Issue.STATUS_CLOSED;
import static org.sonar.api.issue.Issue.STATUS_IN_SANDBOX;
import static org.sonar.db.component.BranchType.PULL_REQUEST;
import static org.sonarsource.compliancereports.dao.AggregationType.PROJECT;

public class IssueStatsUpdater {
  private final IssueIngestionService issueIngestionService;

  public IssueStatsUpdater(IssueIngestionService issueIngestionService) {
    this.issueIngestionService = issueIngestionService;
  }

  public void update(Collection<IssueChange> changes) {
    Map<BranchAndRule, List<IssueChange>> changesByBranchAndRule = changes.stream()
      .filter(change -> change.branch().getBranchType() != PULL_REQUEST)
      .collect(groupingBy(change -> new BranchAndRule(change.branch().getUuid(), change.issue().ruleKey())));

    changesByBranchAndRule.forEach((key, ruleChanges) -> {
      int adjustment = ruleChanges.stream().mapToInt(change ->
        countIssue(change.issue().status(), change.issue().resolution())
          - countIssue(change.originalIssue().getStatus(), change.originalIssue().getResolution())).sum();
      if (adjustment == 0) {
        return;
      }

      DefaultIssue issue = ruleChanges.getFirst().issue();
      int rating = SeverityUtil.getOrdinalFromSeverity(Objects.requireNonNull(issue.severity())) + 1;
      int mqrRating = issue.getImpacts().stream()
        .filter(impact -> impact.softwareQuality() == SoftwareQuality.SECURITY)
        .findFirst()
        .map(impact -> impact.severity().ordinal() + 1)
        .orElse(1);
      issueIngestionService.adjustIssueStats(key.branchUuid(), PROJECT, key.ruleKey().toString(), rating, mqrRating, adjustment);
    });
  }

  private static int countIssue(String status, @Nullable String resolution) {
    return resolution == null && !STATUS_CLOSED.equals(status) && !STATUS_IN_SANDBOX.equals(status) ? 1 : 0;
  }

  public record IssueChange(BranchDto branch, IssueDto originalIssue, DefaultIssue issue) {
  }

  private record BranchAndRule(String branchUuid, RuleKey ruleKey) {
  }
}
