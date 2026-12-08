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
package org.sonar.server.platform.db.migration.version.v202606;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.sonar.db.MigrationDbTester;

import static java.sql.Types.CLOB;
import static java.sql.Types.VARCHAR;
import static org.assertj.core.api.Assertions.assertThat;

class CreateCbomReportsTableTest {
  @RegisterExtension
  final MigrationDbTester db = MigrationDbTester.createEmpty();
  final CreateCbomReportsTable underTest = new CreateCbomReportsTable(db.database());

  @Test
  void createsTableAndIndex() throws SQLException {
    underTest.execute();
    db.assertPrimaryKey("cbom_reports", "pk_cbom_reports", "branch_id");
    for (String column : new String[] {"branch_id", "project_id", "analysis_id"}) {
      db.assertColumnDefinition("cbom_reports", column, VARCHAR, 40, false);
    }
    db.assertColumnDefinition("cbom_reports", "report", CLOB, null, false);
    db.assertIndex("cbom_reports", "cbom_reports_project_id", "project_id");
  }

  @Test
  void isReentrantAndPreservesReports() throws SQLException {
    underTest.execute();
    db.executeInsert("cbom_reports", "branch_id", "branch", "project_id", "project", "analysis_id", "analysis", "report", "{}");
    underTest.execute();
    assertThat(db.countRowsOfTable("cbom_reports")).isEqualTo(1);
  }
}
