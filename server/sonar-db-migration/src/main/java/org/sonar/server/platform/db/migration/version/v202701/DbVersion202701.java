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
package org.sonar.server.platform.db.migration.version.v202701;

import org.sonar.server.platform.db.migration.step.MigrationStepRegistry;
import org.sonar.server.platform.db.migration.version.DbVersion;

public class DbVersion202701 implements DbVersion {

  @Override
  @SuppressWarnings("java:S3937")
  public void addSteps(MigrationStepRegistry registry) {
    registry
      .add(2027_01_000, "Add recent resolution columns to 'sca_ttr_history'", AddRecentColumnsToScaTtrHistoryTable.class)
      .add(2027_01_001, "Create table 'issue_count_latest'", CreateIssueCountLatestTable.class)
      .add(2027_01_002, "Populate 'issue_count_latest' from 'issue_count_history'", PopulateIssueCountLatest.class)
      .add(2027_01_003, "Support attribution on pending Hunter runs", AddTriggeredByAndMakeAnalyzedAtNullableOnHunterAgentRuns.class);
  }
}
