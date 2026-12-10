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
import org.sonar.db.Database;
import org.sonar.server.platform.db.migration.step.DataChange;

/**
 * Rebuilds {@code issue_count_latest} with the newest row of each (entity, entity type, dimension) from
 * {@code issue_count_history}. Clearing existing rows first ensures databases that previously ran the removed
 * {@code 2026_06_031}/{@code 2026_06_032} migrations do not retain stale counts, while keeping retries idempotent.
 */
public class PopulateIssueCountLatest extends DataChange {

  public PopulateIssueCountLatest(Database db) {
    super(db);
  }

  @Override
  protected void execute(Context context) throws SQLException {
    context.prepareUpsert("DELETE FROM issue_count_latest").execute();
    context.prepareUpsert("""
      INSERT INTO issue_count_latest (entity_id, entity_type, dimension_id, recorded_at_epoch, issue_count)
      SELECT ranked.entity_id, ranked.entity_type, ranked.dimension_id, ranked.recorded_at_epoch, ranked.issue_count
      FROM (
        SELECT entity_id, entity_type, dimension_id, recorded_at_epoch, issue_count,
          ROW_NUMBER() OVER (PARTITION BY entity_id, entity_type, dimension_id ORDER BY recorded_at_epoch DESC) AS rank_in_key
        FROM issue_count_history
      ) ranked
      WHERE ranked.rank_in_key = 1
      """)
      .execute()
      .commit();
  }
}
