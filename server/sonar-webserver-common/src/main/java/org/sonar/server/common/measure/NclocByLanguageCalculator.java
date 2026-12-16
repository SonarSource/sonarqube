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
package org.sonar.server.common.measure;

import java.util.HashMap;
import java.util.Map;
import org.sonar.db.DbClient;
import org.sonar.db.DbSession;

/**
 * The ncloc of each language in the instance: the sum, over all projects, of the language distribution of the largest branch
 * of each project.
 */
public class NclocByLanguageCalculator {

  private final DbClient dbClient;
  private final ProjectLocDistributionDataProvider projectLocDistributionDataProvider;

  public NclocByLanguageCalculator(DbClient dbClient, ProjectLocDistributionDataProvider projectLocDistributionDataProvider) {
    this.dbClient = dbClient;
    this.projectLocDistributionDataProvider = projectLocDistributionDataProvider;
  }

  public Map<String, Long> compute() {
    try (DbSession dbSession = dbClient.openSession(false)) {
      Map<String, Long> nclocByLanguage = new HashMap<>();
      projectLocDistributionDataProvider.getProjectLocDistribution(dbSession)
        .forEach(branch -> branch.nclocByLanguage().forEach((language, ncloc) -> nclocByLanguage.merge(language, ncloc, Long::sum)));
      return nclocByLanguage;
    }
  }
}
