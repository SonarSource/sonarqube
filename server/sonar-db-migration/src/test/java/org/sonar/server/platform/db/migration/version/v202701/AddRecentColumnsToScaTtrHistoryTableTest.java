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

import java.sql.SQLException;
import java.sql.Types;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.sonar.db.MigrationDbTester;

import static org.assertj.core.api.Assertions.assertThat;
import static org.sonar.server.platform.db.migration.version.v202701.AddRecentColumnsToScaTtrHistoryTable.COLUMN_SCA_ISSUES_RESOLVED_RECENT;
import static org.sonar.server.platform.db.migration.version.v202701.AddRecentColumnsToScaTtrHistoryTable.COLUMN_TOTAL_MINUTES_TO_RESOLUTION_RECENT;
import static org.sonar.server.platform.db.migration.version.v202701.AddRecentColumnsToScaTtrHistoryTable.TABLE_NAME;

class AddRecentColumnsToScaTtrHistoryTableTest {

  @RegisterExtension
  public final MigrationDbTester db = MigrationDbTester.createForMigrationStep(AddRecentColumnsToScaTtrHistoryTable.class);

  private final AddRecentColumnsToScaTtrHistoryTable underTest = new AddRecentColumnsToScaTtrHistoryTable(db.database());

  @Test
  void execute_shouldAddNotNullableRecentColumnsWithZeroDefaults() throws SQLException {
    db.assertColumnDoesNotExist(TABLE_NAME, COLUMN_TOTAL_MINUTES_TO_RESOLUTION_RECENT);
    db.assertColumnDoesNotExist(TABLE_NAME, COLUMN_SCA_ISSUES_RESOLVED_RECENT);
    insertRow("existing-branch");

    underTest.execute();

    db.assertColumnDefinition(TABLE_NAME, COLUMN_TOTAL_MINUTES_TO_RESOLUTION_RECENT, Types.BIGINT, null, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_SCA_ISSUES_RESOLVED_RECENT, Types.INTEGER, null, false);
    insertRow("new-branch");

    var rows = db.select("SELECT entity_id, total_minutes_to_resolution_recent, sca_issues_resolved_recent FROM sca_ttr_history ORDER BY entity_id");
    assertThat(rows).hasSize(2);
    for (var row : rows) {
      assertThat(((Number) row.get("TOTAL_MINUTES_TO_RESOLUTION_RECENT")).longValue()).isZero();
      assertThat(((Number) row.get("SCA_ISSUES_RESOLVED_RECENT")).intValue()).isZero();
    }
  }

  @Test
  void execute_shouldBeReentrant() throws SQLException {
    underTest.execute();
    underTest.execute();

    db.assertColumnDefinition(TABLE_NAME, COLUMN_TOTAL_MINUTES_TO_RESOLUTION_RECENT, Types.BIGINT, null, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_SCA_ISSUES_RESOLVED_RECENT, Types.INTEGER, null, false);
  }

  private void insertRow(String entityId) {
    db.executeInsert(TABLE_NAME,
      "entity_id", entityId,
      "entity_type", "PROJECT_BRANCH",
      "sca_dimension_id", 1,
      "recorded_at_epoch", 1_700_000_000_000L,
      "total_minutes_to_resolution", 30L,
      "sca_issues_resolved", 2);
  }
}
