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
package org.sonar.db.issue;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.sonar.api.rule.RuleKey;
import org.sonar.core.issue.AnticipatedTransition;

import static org.assertj.core.api.Assertions.assertThat;

class AnticipatedTransitionDtoTest {

  @Test
  void toDto_copies_fields_and_uses_update_date_as_creation_date() {
    AnticipatedTransition anticipatedTransition = new AnticipatedTransition(
      null,
      "projectKey",
      "userUuid",
      RuleKey.parse("rule:key"),
      "message",
      "filePath",
      12,
      "lineHash",
      "transition",
      "comment");

    long before = Instant.now().toEpochMilli();
    AnticipatedTransitionDto dto = AnticipatedTransitionDto.toDto(anticipatedTransition, "uuid", "projectUuid");
    long after = Instant.now().toEpochMilli();

    assertThat(dto.getUuid()).isEqualTo("uuid");
    assertThat(dto.getProjectUuid()).isEqualTo("projectUuid");
    assertThat(dto.getUserUuid()).isEqualTo("userUuid");
    assertThat(dto.getTransition()).isEqualTo("transition");
    assertThat(dto.getComment()).isEqualTo("comment");
    assertThat(dto.getLine()).isEqualTo(12);
    assertThat(dto.getMessage()).isEqualTo("message");
    assertThat(dto.getLineHash()).isEqualTo("lineHash");
    assertThat(dto.getRuleKey()).isEqualTo("rule:key");
    assertThat(dto.getFilePath()).isEqualTo("filePath");
    assertThat(dto.getCreatedAt()).isBetween(before, after);
  }
}
