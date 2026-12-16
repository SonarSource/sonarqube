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

import java.util.LinkedHashMap;
import java.util.Map;

import static java.lang.String.format;

/**
 * Loc distribution per language for the largest branch in a project.
 *
 * @param locDistribution the ncloc of each language, as stored in the measure: {@code <language>=<ncloc>;<language>=<ncloc>}
 */
public record ProjectLocDistributionDto(String projectUuid, String branchUuid, String locDistribution) {

  /**
   * @return the ncloc by language key, in the order of {@link #locDistribution()}
   * @throws IllegalStateException if an entry has no ncloc, or a ncloc that is not a number, naming the branch whose measure must
   *   be fixed
   */
  public Map<String, Long> nclocByLanguage() {
    Map<String, Long> nclocByLanguage = new LinkedHashMap<>();
    for (String languageAndNcloc : locDistribution.split(";")) {
      try {
        String[] parts = languageAndNcloc.split("=");
        nclocByLanguage.merge(parts[0], Long.parseLong(parts[1]), Long::sum);
      } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
        throw new IllegalStateException(format("Malformed entry '%s' in the ncloc language distribution of branch %s of project %s",
          languageAndNcloc, branchUuid, projectUuid), e);
      }
    }
    return nclocByLanguage;
  }
}
