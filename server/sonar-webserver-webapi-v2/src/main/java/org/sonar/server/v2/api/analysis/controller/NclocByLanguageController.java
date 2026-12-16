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

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.extensions.Extension;
import io.swagger.v3.oas.annotations.extensions.ExtensionProperty;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.annotation.Nullable;
import org.sonar.server.v2.api.analysis.response.NclocByLanguageRestResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import static org.sonar.server.v2.WebApiEndpoints.INTERNAL;
import static org.sonar.server.v2.WebApiEndpoints.NCLOC_BY_LANGUAGE_ENDPOINT;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

@RequestMapping(value = NCLOC_BY_LANGUAGE_ENDPOINT, produces = APPLICATION_JSON_VALUE)
@ResponseStatus(OK)
@RestController
@Tag(name = "Analysis")
public interface NclocByLanguageController {

  @GetMapping
  @Operation(summary = "Get the number of lines of code of each language across the instance",
    description = """
      Get the number of non-comment lines of code of each language, summed over all the projects of the instance, public and private. \
      Each project counts its largest branch, pull requests included. Only the languages that have lines of code are returned.
      The numbers are computed at most once a day, so they can be up to 24 hours old: 'computedAt' is when they were computed.
      During an analysis, pass the key of the analyzed project: it requires the permission to analyze the project. Without a project key, \
      requires the 'Administer System' permission.""",
    extensions = @Extension(properties = {@ExtensionProperty(name = INTERNAL, value = "true")}))
  NclocByLanguageRestResponse getNclocByLanguage(
    @RequestParam(value = "projectKey", required = false)
    @Parameter(description = "Key of the project being analyzed, used to check the permissions during an analysis.")
    @Nullable String projectKey);

}
