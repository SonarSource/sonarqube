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
package org.sonar.server.v2.api.analysis.controller;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.sonar.server.v2.api.analysis.response.NclocByLanguageRestResponse;
import org.sonar.server.v2.api.analysis.service.NclocByLanguageHandler;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.sonar.server.v2.WebApiEndpoints.NCLOC_BY_LANGUAGE_ENDPOINT;
import static org.sonar.server.v2.api.ControllerTester.getMockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DefaultNclocByLanguageControllerTest {

  private static final NclocByLanguageRestResponse RESPONSE = new NclocByLanguageRestResponse(Map.of("abl", 1200L, "java", 5000L),
    Instant.parse("2027-01-05T10:00:00Z"));
  private static final String RESPONSE_JSON = """
    {
      "nclocByLanguage": {"abl": 1200, "java": 5000},
      "computedAt": "2027-01-05T10:00:00Z"
    }
    """;

  private final NclocByLanguageHandler handler = mock(NclocByLanguageHandler.class);

  private final MockMvc mockMvc = getMockMvc(new DefaultNclocByLanguageController(handler));

  @Test
  void getNclocByLanguage_shouldReturnTheNclocAsJson_forTheAnalyzedProject() throws Exception {
    when(handler.getNclocByLanguage("my-project")).thenReturn(RESPONSE);

    mockMvc.perform(get(NCLOC_BY_LANGUAGE_ENDPOINT).param("projectKey", "my-project"))
      .andExpect(status().isOk())
      .andExpect(content().json(RESPONSE_JSON, JsonCompareMode.STRICT));
  }

  @Test
  void getNclocByLanguage_shouldReturnTheNclocAsJson_withoutProjectKey() throws Exception {
    when(handler.getNclocByLanguage(null)).thenReturn(RESPONSE);

    mockMvc.perform(get(NCLOC_BY_LANGUAGE_ENDPOINT))
      .andExpect(status().isOk())
      .andExpect(content().json(RESPONSE_JSON, JsonCompareMode.STRICT));
  }
}
