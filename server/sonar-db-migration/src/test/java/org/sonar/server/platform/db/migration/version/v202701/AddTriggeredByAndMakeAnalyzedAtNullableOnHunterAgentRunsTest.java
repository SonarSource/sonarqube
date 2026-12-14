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
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.sonar.db.ColumnMetadata;
import org.sonar.db.Database;
import org.sonar.db.DatabaseUtils;
import org.sonar.db.MigrationDbTester;
import org.sonar.db.dialect.MsSql;
import org.sonar.db.dialect.Oracle;
import org.sonar.server.platform.db.migration.sql.AddColumnsBuilder;
import org.sonar.server.platform.db.migration.step.DdlChange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_MOCKS;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.sonar.server.platform.db.migration.def.VarcharColumnDef.newVarcharColumnDefBuilder;

class AddTriggeredByAndMakeAnalyzedAtNullableOnHunterAgentRunsTest {
  private static final String TABLE = "hunter_agent_runs";
  private static final String INDEX = "idx_hunter_runs_br_analyzed";

  @RegisterExtension
  final MigrationDbTester db = MigrationDbTester.createForMigrationStep(AddTriggeredByAndMakeAnalyzedAtNullableOnHunterAgentRuns.class);

  private final AddTriggeredByAndMakeAnalyzedAtNullableOnHunterAgentRuns migration =
    new AddTriggeredByAndMakeAnalyzedAtNullableOnHunterAgentRuns(db.database());

  @Test
  void addsAttributionAndAllowsPendingRuns() throws SQLException {
    migration.execute();
    assertMigrated();
  }

  @Test
  void canRunAgain() throws SQLException {
    migration.execute();
    migration.execute();
    assertMigrated();
  }

  @Test
  void resumesAfterAddingAttribution() throws SQLException {
    try (var connection = db.openConnection(); var statement = connection.createStatement()) {
      statement.execute(new AddColumnsBuilder(db.database().getDialect(), TABLE)
        .addColumn(newVarcharColumnDefBuilder().setColumnName("triggered_by").setLimit(255).setIsNullable(true).build())
        .build());
      if (!connection.getAutoCommit()) {
        connection.commit();
      }
    }
    migration.execute();
    assertMigrated();
  }

  @ParameterizedTest
  @CsvSource({"false,true", "false,false", "true,false", "true,true"})
  void sqlServerRestoresTheIndexInOrder(boolean nullable, boolean hasIndex) throws SQLException {
    Database database = mock(Database.class, RETURNS_MOCKS);
    when(database.getDialect()).thenReturn(new MsSql());
    var column = mock(ColumnMetadata.class);
    when(column.nullable()).thenReturn(nullable);
    var context = mock(DdlChange.Context.class);
    try (var metadata = mockStatic(DatabaseUtils.class)) {
      metadata.when(() -> DatabaseUtils.tableColumnExists(any(), eq(TABLE), eq("triggered_by"))).thenReturn(true);
      metadata.when(() -> DatabaseUtils.getColumnMetadata(any(), eq(TABLE), eq("analyzed_at"))).thenReturn(column);
      metadata.when(() -> DatabaseUtils.indexExistsIgnoreCase(eq(TABLE), eq(INDEX), any())).thenReturn(hasIndex);
      new AddTriggeredByAndMakeAnalyzedAtNullableOnHunterAgentRuns(database).execute(context);

      var order = inOrder(context);
      if (!nullable && hasIndex) {
        order.verify(context).execute("DROP INDEX " + INDEX + " ON " + TABLE);
      }
      if (!nullable) {
        order.verify(context).execute(List.of("ALTER TABLE hunter_agent_runs ALTER COLUMN analyzed_at BIGINT NULL"));
      }
      if (!nullable || !hasIndex) {
        order.verify(context).execute(List.of("CREATE INDEX idx_hunter_runs_br_analyzed ON hunter_agent_runs (org_id, project_id, branch_id, analyzed_at DESC)"));
      }
      verifyNoMoreInteractions(context);
    }
  }

  @Test
  void failsWhenAnalyzedAtColumnIsMissing() {
    Database database = mock(Database.class, RETURNS_MOCKS);
    var context = mock(DdlChange.Context.class);
    try (var metadata = mockStatic(DatabaseUtils.class)) {
      metadata.when(() -> DatabaseUtils.tableColumnExists(any(), eq(TABLE), eq("triggered_by"))).thenReturn(true);
      metadata.when(() -> DatabaseUtils.getColumnMetadata(any(), eq(TABLE), eq("analyzed_at"))).thenReturn(null);
      var underTest = new AddTriggeredByAndMakeAnalyzedAtNullableOnHunterAgentRuns(database);

      assertThatThrownBy(() -> underTest.execute(context))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Column hunter_agent_runs.analyzed_at does not exist");
      verifyNoInteractions(context);
    }
  }

  private void assertMigrated() throws SQLException {
    db.assertColumnDefinition(TABLE, "triggered_by", Types.VARCHAR, 255, true);
    db.assertColumnDefinition(TABLE, "analyzed_at", Types.BIGINT, null, true);
    if (Oracle.ID.equals(db.database().getDialect().getId())) {
      try (var connection = db.openConnection()) {
        assertThat(DatabaseUtils.indexExistsIgnoreCase(TABLE, INDEX, connection)).isTrue();
      }
    } else {
      db.assertIndex(TABLE, INDEX, "org_id", "project_id", "branch_id", "analyzed_at");
    }
  }
}
