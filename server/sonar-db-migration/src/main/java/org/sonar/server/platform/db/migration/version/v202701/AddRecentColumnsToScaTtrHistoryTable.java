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

import java.sql.Connection;
import java.sql.SQLException;
import org.sonar.db.Database;
import org.sonar.server.platform.db.migration.sql.AddColumnsBuilder;
import org.sonar.server.platform.db.migration.step.DdlChange;

import static org.sonar.db.DatabaseUtils.tableColumnExists;
import static org.sonar.server.platform.db.migration.def.BigIntegerColumnDef.newBigIntegerColumnDefBuilder;
import static org.sonar.server.platform.db.migration.def.IntegerColumnDef.newIntegerColumnDefBuilder;

public class AddRecentColumnsToScaTtrHistoryTable extends DdlChange {

  static final String TABLE_NAME = "sca_ttr_history";
  static final String COLUMN_TOTAL_MINUTES_TO_RESOLUTION_RECENT = "total_minutes_to_resolution_recent";
  static final String COLUMN_SCA_ISSUES_RESOLVED_RECENT = "sca_issues_resolved_recent";

  public AddRecentColumnsToScaTtrHistoryTable(Database db) {
    super(db);
  }

  @Override
  public void execute(Context context) throws SQLException {
    try (Connection connection = getDatabase().getDataSource().getConnection()) {
      if (!tableColumnExists(connection, TABLE_NAME, COLUMN_TOTAL_MINUTES_TO_RESOLUTION_RECENT)) {
        context.execute(new AddColumnsBuilder(getDialect(), TABLE_NAME)
          .addColumn(newBigIntegerColumnDefBuilder()
            .setColumnName(COLUMN_TOTAL_MINUTES_TO_RESOLUTION_RECENT)
            .setIsNullable(false)
            .setDefaultValue(0L)
            .build())
          .build());
      }
      if (!tableColumnExists(connection, TABLE_NAME, COLUMN_SCA_ISSUES_RESOLVED_RECENT)) {
        context.execute(new AddColumnsBuilder(getDialect(), TABLE_NAME)
          .addColumn(newIntegerColumnDefBuilder()
            .setColumnName(COLUMN_SCA_ISSUES_RESOLVED_RECENT)
            .setIsNullable(false)
            .setDefaultValue(0)
            .build())
          .build());
      }
    }
  }
}
