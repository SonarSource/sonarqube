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
package org.sonar.ce.task.projectanalysis.history;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.sonar.ce.task.projectanalysis.issue.fixedissues.FixedIssueForHistoryRepository;
import org.sonar.ce.task.projectanalysis.issue.introducedissues.IntroducedIssueVisitor;
import org.sonarsource.history.model.BranchType;
import org.sonarsource.history.model.FixedIssueForHistory;
import org.sonarsource.history.model.IntroducedIssueForHistory;
import org.sonarsource.history.server.service.IssueIntroductionHistoryRecordingService;
import org.sonarsource.history.server.service.IssueResolutionHistoryRecordingService;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectIssueTtrHistoryRecorderTest {

  private final FixedIssueForHistoryRepository fixedIssueForHistoryRepository = mock();
  private final IssueResolutionHistoryRecordingService issueResolutionHistoryRecordingService = mock();
  private final IntroducedIssueVisitor introducedIssueVisitor = mock();
  private final IssueIntroductionHistoryRecordingService issueIntroductionHistoryRecordingService = mock();

  private final ProjectIssueTtrHistoryRecorder underTest = new ProjectIssueTtrHistoryRecorder(fixedIssueForHistoryRepository,
    issueResolutionHistoryRecordingService, introducedIssueVisitor, issueIntroductionHistoryRecordingService);

  @Test
  void recordTtrHistory_shouldPassFixedIssuesToHistoryRecordingService() {
    Set<FixedIssueForHistory> fixedIssues = Set.of(
      new FixedIssueForHistory(
        "issueUuid",
        "projectUuid",
        123L,
        456L,
        678L,
        "bug",
        "branchUuid",
        "issueSeverity",
        Map.of("SECURITY", "MAJOR"),
        "OPEN",
        BranchType.LONG,
        null
      )
    );
    when(fixedIssueForHistoryRepository.getFixedIssues()).thenReturn(fixedIssues);

    underTest.recordTtrHistory("entityUuid");

    verify(issueResolutionHistoryRecordingService).recordFixedIssues(fixedIssues);
  }

  @Test
  void recordTtrHistory_shouldPassIntroducedIssuesToIntroductionRecordingService() {
    List<IntroducedIssueForHistory> introducedIssues = List.of(
      new IntroducedIssueForHistory("issueUuid", "branchUuid", 123L, "BUG", "MAJOR", Map.of("RELIABILITY", "HIGH")));
    when(introducedIssueVisitor.getIntroducedIssues()).thenReturn(introducedIssues);

    underTest.recordTtrHistory("entityUuid");

    verify(issueIntroductionHistoryRecordingService).recordIntroducedIssues(introducedIssues);
  }
}
