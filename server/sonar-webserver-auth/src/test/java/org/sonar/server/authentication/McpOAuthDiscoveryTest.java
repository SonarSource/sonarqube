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
package org.sonar.server.authentication;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class McpOAuthDiscoveryTest {

  @ParameterizedTest
  @ValueSource(strings = {
    "/.well-known/oauth-authorization-server/sonarqube",
    "/.well-known/oauth-authorization-server/tools/sonar.qube-1_~",
    "/.well-known/oauth-protected-resource/sonarqube/mcp",
    "/.well-known/oauth-protected-resource/tools/sonar.qube-1_~/mcp",
    "/.well-known/oauth-protected-resource/mcp/mcp",
    "/.well-known/oauth-authorization-server/qualit%C3%A9",
    "/.well-known/oauth-authorization-server/a,b+c=d@e:f!$&'()*",
    "/.well-known/oauth-protected-resource/qualit%c3%a9/mcp"
  })
  void issuer_metadata_paths_are_recognized(String path) {
    assertThat(McpOAuthDiscovery.isIssuerMetadataPath(path)).isTrue();
    assertThat(McpOAuthDiscovery.isMetadataPath(path)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {
    "/.well-known/oauth-authorization-server",
    "/.well-known/oauth-authorization-server/",
    "/.well-known/oauth-authorization-server//sonarqube",
    "/.well-known/oauth-authorization-server/sonarqube/",
    "/.well-known/oauth-authorization-serverfoo",
    "/.well-known/oauth-authorization-server/../api",
    "/.well-known/oauth-authorization-server/./sonarqube",
    "/.well-known/oauth-authorization-server/.sonarqube",
    "/.well-known/oauth-authorization-server/sonar%2Fqube",
    "/.well-known/oauth-authorization-server/sonarqube;jsessionid=1",
    "/.well-known/oauth-authorization-server/%2e%2e",
    "/.well-known/oauth-authorization-server/sonar%2fqube",
    "/.well-known/oauth-authorization-server/sonar%5Cqube",
    "/.well-known/oauth-authorization-server/sonar%3Bjsessionid=1",
    "/.well-known/oauth-authorization-server/sonar%25qube",
    "/.well-known/oauth-authorization-server/sonar%00qube",
    "/.well-known/oauth-authorization-server/sonar%7Fqube",
    "/.well-known/oauth-authorization-server/sonar%",
    "/.well-known/oauth-authorization-server/sonar%C",
    "/.well-known/oauth-authorization-server/sonar%G1",
    "/.well-known/oauth-authorization-server/sonar qube",
    "/.well-known/oauth-authorization-server/sonar|qube",
    "/.well-known/oauth-authorization-server/sonar\\qube",
    "/.well-known/oauth-protected-resource",
    "/.well-known/oauth-protected-resource/mcp",
    "/.well-known/oauth-protected-resource/sonarqube",
    "/.well-known/oauth-protected-resource/sonarqube/mcp/",
    "/.well-known/oauth-protected-resource//sonarqube/mcp",
    "/.well-known/oauth-protected-resourcefoo/mcp",
    "/.well-known/oauth-protected-resource/../api/mcp",
    "/.well-known/oauth-protected-resource/%2e%2e/api/mcp",
    "/.well-known/oauth-protected-resource/sonarqube;jsessionid=1/mcp"
  })
  void other_paths_are_not_issuer_metadata_paths(String path) {
    assertThat(McpOAuthDiscovery.isIssuerMetadataPath(path)).isFalse();
  }

  @Test
  void deeply_nested_paths_are_matched_without_exhausting_the_stack() {
    String segments = "/a".repeat(100_000);

    assertThat(McpOAuthDiscovery.isIssuerMetadataPath(McpOAuthDiscovery.AUTHORIZATION_METADATA_PATH + segments)).isTrue();
    assertThat(McpOAuthDiscovery.isIssuerMetadataPath(McpOAuthDiscovery.RESOURCE_METADATA_BASE_PATH + segments + McpOAuthDiscovery.MCP_PATH)).isTrue();
    assertThat(McpOAuthDiscovery.isIssuerMetadataPath(McpOAuthDiscovery.RESOURCE_METADATA_BASE_PATH + segments)).isFalse();
  }

  @Test
  void well_known_paths_are_recognized() {
    assertThat(McpOAuthDiscovery.isWellKnownPath("/.well-known/anything")).isTrue();
    assertThat(McpOAuthDiscovery.isWellKnownPath("/.well-known")).isFalse();
    assertThat(McpOAuthDiscovery.isWellKnownPath("/mcp")).isFalse();
  }
}

