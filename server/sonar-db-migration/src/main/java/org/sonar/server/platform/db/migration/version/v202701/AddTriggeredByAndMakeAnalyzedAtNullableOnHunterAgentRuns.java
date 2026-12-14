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
import org.sonar.db.DatabaseUtils;
import org.sonar.db.dialect.MsSql;
import org.sonar.server.platform.db.migration.sql.AddColumnsBuilder;
import org.sonar.server.platform.db.migration.sql.AlterColumnsBuilder;
import org.sonar.server.platform.db.migration.sql.CreateIndexBuilder;
import org.sonar.server.platform.db.migration.step.DdlChange;

import static org.sonar.server.platform.db.migration.def.BigIntegerColumnDef.newBigIntegerColumnDefBuilder;
import static org.sonar.server.platform.db.migration.def.VarcharColumnDef.newVarcharColumnDefBuilder;

public class AddTriggeredByAndMakeAnalyzedAtNullableOnHunterAgentRuns extends DdlChange {
  private static final String TABLE = "hunter_agent_runs";
  private static final String INDEX = "idx_hunter_runs_br_analyzed";
  private static final String ANALYZED_AT = "analyzed_at";
  private static final String TRIGGERED_BY = "triggered_by";

  public AddTriggeredByAndMakeAnalyzedAtNullableOnHunterAgentRuns(Database db) {
    super(db);
  }

  @Override
  public void execute(Context context) throws SQLException {
    try (Connection connection = getDatabase().getDataSource().getConnection()) {
      if (!DatabaseUtils.tableColumnExists(connection, TABLE, TRIGGERED_BY)) {
        context.execute(new AddColumnsBuilder(getDialect(), TABLE)
          .addColumn(newVarcharColumnDefBuilder().setColumnName(TRIGGERED_BY).setLimit(255).setIsNullable(true).build())
          .build());
      }
      var column = DatabaseUtils.getColumnMetadata(connection, TABLE, ANALYZED_AT);
      if (column == null) {
        throw new IllegalStateException("Column " + TABLE + "." + ANALYZED_AT + " does not exist");
      }
      boolean needsAlter = !column.nullable();
      if (MsSql.ID.equals(getDialect().getId())) {
        updateSqlServer(context, needsAlter, DatabaseUtils.indexExistsIgnoreCase(TABLE, INDEX, connection));
      } else if (needsAlter) {
        makeAnalyzedAtNullable(context);
      }
    }
  }

  private void updateSqlServer(Context context, boolean needsAlter, boolean hasIndex) {
    if (!needsAlter && hasIndex) {
      return;
    }
    if (hasIndex) {
      context.execute("DROP INDEX " + INDEX + " ON " + TABLE);
    }
    if (needsAlter) {
      makeAnalyzedAtNullable(context);
    }
    context.execute(new CreateIndexBuilder(getDialect())
      .setTable(TABLE)
      .setName(INDEX)
      .setUnique(false)
      .addColumn("org_id", false)
      .addColumn("project_id", false)
      .addColumn("branch_id", false)
      .addColumn(ANALYZED_AT, true, true)
      .build());
  }

  private void makeAnalyzedAtNullable(Context context) {
    context.execute(new AlterColumnsBuilder(getDialect(), TABLE)
      .updateColumn(newBigIntegerColumnDefBuilder().setColumnName(ANALYZED_AT).setIsNullable(true).build())
      .build());
  }
}
