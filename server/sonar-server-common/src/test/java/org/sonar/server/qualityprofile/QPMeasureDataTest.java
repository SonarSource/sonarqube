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
package org.sonar.server.qualityprofile;

import java.util.List;
import org.junit.Test;
import org.sonar.core.util.UtcDateUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

public class QPMeasureDataTest {

  @Test
  public void toJson_then_fromJson_preserves_profiles() {
    QualityProfile profile = new QualityProfile("qpKey", "qpName", "java", UtcDateUtils.parseDateTime("2014-01-14T12:00:00+0000"));

    String json = QPMeasureData.toJson(new QPMeasureData(List.of(profile)));
    QPMeasureData result = QPMeasureData.fromJson(json);

    assertThat(json).contains("\"rulesUpdatedAt\":\"2014-01-14T12:00:00+0000\"");
    assertThat(result.getProfiles())
      .extracting(QualityProfile::getQpKey, QualityProfile::getQpName, QualityProfile::getLanguageKey, QualityProfile::getRulesUpdatedAt)
      .containsExactly(tuple("qpKey", "qpName", "java", profile.getRulesUpdatedAt()));
  }
}
