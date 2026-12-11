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
package org.sonar.server.v2.config;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.sonar.core.platform.EditionProvider.Edition;
import org.sonar.core.platform.PlatformEditionProvider;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.springframework.beans.factory.ObjectProvider;

class CommunityOperationIdCustomizerTest {
  private final ServerWebConfig serverWebConfig = new ServerWebConfig();

  @Test
  void renamesPinnedOperationIdsOnlyInCommunity() {
    OpenAPI openAPI = openAPIWithPinnedIds();

    serverWebConfig.communityOperationIdCustomizer(editionProvider(Edition.COMMUNITY)).customise(openAPI);

    assertThat(operationIds(openAPI))
      .containsExactlyInAnyOrder("create_1", "create_2", "create_3", "create_4", "search_3", "delete", "create_9");
  }

  @Test
  void preservesPinnedOperationIdsOutsideCommunity() {
    OpenAPI openAPI = openAPIWithPinnedIds();

    serverWebConfig.communityOperationIdCustomizer(editionProvider(Edition.ENTERPRISE)).customise(openAPI);

    assertThat(operationIds(openAPI)).containsExactlyInAnyOrder("create_5", "create_6", "create_7", "create_8", "search_6", "delete_3", "create_9");
  }

  @Test
  void renamesPinnedOperationIdsWhenEditionProviderIsUnavailable() {
    ObjectProvider<PlatformEditionProvider> editionProvider = mock();
    OpenAPI openAPI = openAPIWithPinnedIds();

    serverWebConfig.communityOperationIdCustomizer(editionProvider).customise(openAPI);

    assertThat(operationIds(openAPI))
      .containsExactlyInAnyOrder("create_1", "create_2", "create_3", "create_4", "search_3", "delete", "create_9");
  }

  private static ObjectProvider<PlatformEditionProvider> editionProvider(Edition edition) {
    PlatformEditionProvider platformEditionProvider = mock();
    when(platformEditionProvider.get()).thenReturn(Optional.of(edition));
    ObjectProvider<PlatformEditionProvider> editionProvider = mock();
    when(editionProvider.getIfAvailable()).thenReturn(platformEditionProvider);
    return editionProvider;
  }

  private static OpenAPI openAPIWithPinnedIds() {
    Paths paths = new Paths()
      .addPathItem("/gitlab-configurations", new PathItem().post(operation("create_5")))
      .addPathItem("/rules", new PathItem().post(operation("create_6")))
      .addPathItem("/groups", new PathItem().post(operation("create_7")))
      .addPathItem("/memberships", new PathItem().post(operation("create_8")))
      .addPathItem("/agentic/jobs", new PathItem().get(operation("search_6")))
      .addPathItem("/memberships/{id}", new PathItem().delete(operation("delete_3")))
      .addPathItem("/other", new PathItem().post(operation("create_9")));
    return new OpenAPI().paths(paths);
  }

  private static Operation operation(String operationId) {
    return new Operation().operationId(operationId);
  }

  private static List<String> operationIds(OpenAPI openAPI) {
    return openAPI.getPaths().values().stream()
      .flatMap(pathItem -> pathItem.readOperations().stream())
      .map(Operation::getOperationId)
      .toList();
  }
}
