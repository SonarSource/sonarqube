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

import static java.sql.Types.BIGINT;
import static java.sql.Types.CLOB;
import static java.sql.Types.VARCHAR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.sonar.server.platform.db.migration.version.v202606.CreateArchOrgModelsTable.COLUMN_CREATED_AT;
import static org.sonar.server.platform.db.migration.version.v202606.CreateArchOrgModelsTable.COLUMN_MODEL;
import static org.sonar.server.platform.db.migration.version.v202606.CreateArchOrgModelsTable.COLUMN_ORGANIZATION_ID;
import static org.sonar.server.platform.db.migration.version.v202606.CreateArchOrgModelsTable.COLUMN_UPDATED_AT;
import static org.sonar.server.platform.db.migration.version.v202606.CreateArchOrgModelsTable.COLUMN_UUID;
import static org.sonar.server.platform.db.migration.version.v202606.CreateArchOrgModelsTable.INDEX_ORGANIZATION;
import static org.sonar.server.platform.db.migration.version.v202606.CreateArchOrgModelsTable.TABLE_NAME;

class CreateArchOrgModelsTableTest {

  @RegisterExtension
  final MigrationDbTester db = MigrationDbTester.createEmpty();

  private final CreateArchOrgModelsTable underTest = new CreateArchOrgModelsTable(db.database());

  @Test
  void creates_table_with_unique_index_on_organization() throws SQLException {
    db.assertTableDoesNotExist(TABLE_NAME);

    underTest.execute();

    db.assertPrimaryKey(TABLE_NAME, "pk_arch_org_models", COLUMN_UUID);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_UUID, VARCHAR, 40, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_ORGANIZATION_ID, VARCHAR, 40, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_MODEL, CLOB, null, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_CREATED_AT, BIGINT, null, false);
    db.assertColumnDefinition(TABLE_NAME, COLUMN_UPDATED_AT, BIGINT, null, false);
    db.assertUniqueIndex(TABLE_NAME, INDEX_ORGANIZATION, COLUMN_ORGANIZATION_ID);
  }

  @Test
  void is_reentrant_and_preserves_existing_models() throws SQLException {
    underTest.execute();
    db.executeInsert(TABLE_NAME,
      COLUMN_UUID, "model-uuid",
      COLUMN_ORGANIZATION_ID, "org-uuid",
      COLUMN_MODEL, "{\"components\":[],\"constraints\":[]}",
      COLUMN_CREATED_AT, 1000L,
      COLUMN_UPDATED_AT, 2000L);
    var existing = db.selectFirst("SELECT * FROM arch_org_models");

    underTest.execute();

    assertThat(db.selectFirst("SELECT * FROM arch_org_models")).isEqualTo(existing);
    db.assertUniqueIndex(TABLE_NAME, INDEX_ORGANIZATION, COLUMN_ORGANIZATION_ID);
  }
}
