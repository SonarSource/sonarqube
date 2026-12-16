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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

class ProjectLocDistributionDtoTest {

  @Test
  void nclocByLanguage_shouldParseTheDistribution_inItsOrder() {
    ProjectLocDistributionDto dto = new ProjectLocDistributionDto("project-uuid", "branch-uuid", "java=100;abl=1200;xml=7");

    assertThat(dto.nclocByLanguage()).containsExactly(entry("java", 100L), entry("abl", 1200L), entry("xml", 7L));
  }

  @ParameterizedTest
  @ValueSource(strings = {"abl=", "xml", "cls=12a"})
  void nclocByLanguage_shouldFail_withTheBranch_whenAnEntryIsMalformed(String entry) {
    ProjectLocDistributionDto dto = new ProjectLocDistributionDto("project-uuid", "branch-uuid", "java=100;" + entry + ";js=3");

    assertThatThrownBy(dto::nclocByLanguage)
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("Malformed entry '" + entry + "' in the ncloc language distribution of branch branch-uuid of project project-uuid");
  }
}
