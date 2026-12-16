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
package org.sonar.server.platform.telemetry;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.sonar.server.common.measure.NclocByLanguageCalculator;
import org.sonar.telemetry.core.Dimension;
import org.sonar.telemetry.core.Granularity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.sonar.server.platform.telemetry.TelemetryNclocProvider.METRIC_KEY;

class TelemetryNclocProviderTest {

  private final NclocByLanguageCalculator nclocByLanguageCalculator = mock(NclocByLanguageCalculator.class);

  @Test
  void getValues_returnsTheNclocOfEachLanguage() {
    TelemetryNclocProvider telemetryNclocProvider = new TelemetryNclocProvider(nclocByLanguageCalculator);
    when(nclocByLanguageCalculator.compute()).thenReturn(Map.of("java", 22000L, "js", 1500L));

    assertEquals(METRIC_KEY, telemetryNclocProvider.getMetricKey());
    assertEquals(Granularity.DAILY, telemetryNclocProvider.getGranularity());
    assertEquals(Dimension.LANGUAGE, telemetryNclocProvider.getDimension());
    assertThat(telemetryNclocProvider.getValues()).containsOnly(Map.entry("java", 22000L), Map.entry("js", 1500L));
  }
}
