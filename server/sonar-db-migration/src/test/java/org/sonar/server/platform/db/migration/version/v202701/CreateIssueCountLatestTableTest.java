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

import static org.sonar.server.platform.db.migration.version.v202701.CreateIssueCountLatestTable.COLUMN_DIMENSION_ID;
import static org.sonar.server.platform.db.migration.version.v202701.CreateIssueCountLatestTable.COLUMN_ENTITY_ID;
import static org.sonar.server.platform.db.migration.version.v202701.CreateIssueCountLatestTable.COLUMN_ENTITY_TYPE;
import static org.sonar.server.platform.db.migration.version.v202701.CreateIssueCountLatestTable.COLUMN_ISSUE_COUNT;
import static org.sonar.server.platform.db.migration.version.v202701.CreateIssueCountLatestTable.COLUMN_RECORDED_AT_EPOCH;
import static org.sonar.server.platform.db.migration.version.v202701.CreateIssueCountLatestTable.ENTITY_ID_SIZE;
import static org.sonar.server.platform.db.migration.version.v202701.CreateIssueCountLatestTable.ENTITY_TYPE_SIZE;
import static org.sonar.server.platform.db.migration.version.v202701.CreateIssueCountLatestTable.PK_CONSTRAINT;
import static org.sonar.server.platform.db.migration.version.v202701.CreateIssueCountLatestTable.TABLE_NAME;

class CreateIssueCountLatestTableTest {

  @RegisterExtension
  public final MigrationDbTester db = MigrationDbTester.createForMigrationStep(CreateIssueCountLatestTable.class);

  private final CreateIssueCountLatestTable underTest = new CreateIssueCountLatestTable(db.database());

  @Test
  void execute_shouldCreateTableWithPrimaryKeyAndColumns() throws SQLException {
    db.assertTableDoesNotExist(TABLE_NAME);

    underTest.execute();

    db.assertTableExists(TABLE_NAME);
    db.assertPrimaryKey(TABLE_NAME, PK_CONSTRAINT, COLUMN_ENTITY_ID, COLUMN_ENTITY_TYPE, COLUMN_DIMENSION_ID);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_ENTITY_ID, Types.VARCHAR, ENTITY_ID_SIZE, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_ENTITY_TYPE, Types.VARCHAR, ENTITY_TYPE_SIZE, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_DIMENSION_ID, Types.INTEGER, null, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_RECORDED_AT_EPOCH, Types.BIGINT, null, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_ISSUE_COUNT, Types.INTEGER, null, false);
  }

  @Test
  void execute_whenTableAlreadyExists_shouldBeIdempotent() throws SQLException {
    underTest.execute();
    underTest.execute();

    db.assertTableExists(TABLE_NAME);
    db.assertPrimaryKey(TABLE_NAME, PK_CONSTRAINT, COLUMN_ENTITY_ID, COLUMN_ENTITY_TYPE, COLUMN_DIMENSION_ID);
  }
}
