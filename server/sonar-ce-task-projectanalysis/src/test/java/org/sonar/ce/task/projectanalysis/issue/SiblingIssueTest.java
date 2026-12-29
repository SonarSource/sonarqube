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
package org.sonar.ce.task.projectanalysis.issue;

import java.time.Instant;
import java.util.Date;
import org.junit.Test;
import org.sonar.api.issue.Issue;
import org.sonar.api.rule.RuleKey;
import org.sonar.db.component.BranchType;

import static org.assertj.core.api.Assertions.assertThat;

public class SiblingIssueTest {

  private static final RuleKey RULE_KEY = RuleKey.of("java", "S1");

  @Test
  public void getUpdateDate_returns_null_when_update_date_is_null() {
    SiblingIssue underTest = newSiblingIssue(null);

    assertThat(underTest.getUpdateDate()).isNull();
  }

  @Test
  public void getUpdateDate_returns_update_date_as_instant() {
    SiblingIssue underTest = newSiblingIssue(new Date(1_500_000_000_000L));

    assertThat(underTest.getUpdateDate()).isEqualTo(Instant.ofEpochMilli(1_500_000_000_000L));
  }

  private static SiblingIssue newSiblingIssue(Date updateDate) {
    return new SiblingIssue("key", 1, "message", "lineHash", RULE_KEY, Issue.STATUS_OPEN, "prKey", BranchType.PULL_REQUEST, updateDate);
  }
}
