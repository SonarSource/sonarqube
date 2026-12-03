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

import java.util.Arrays;
import java.util.Set;

@SuppressWarnings("java:S1075")
public interface McpOAuthDiscovery {
  String WELL_KNOWN_PREFIX = "/.well-known/";
  String MCP_PATH = "/mcp";
  String RESOURCE_METADATA_BASE_PATH = "/.well-known/oauth-protected-resource";
  String RESOURCE_METADATA_PATH = RESOURCE_METADATA_BASE_PATH + MCP_PATH;
  String AUTHORIZATION_METADATA_PATH = "/.well-known/oauth-authorization-server";
  String AUTHORIZATION_PATH = "/oauth2/authorize";
  String TOKEN_PATH = "/oauth2/token";
  String CONSENT_PATH = "/oauth/consent";
  Set<String> AUTHORIZATION_SERVER_PATHS = Set.of(AUTHORIZATION_PATH, TOKEN_PATH);

  boolean isEnabled();

  String challenge();

  static boolean isMetadataPath(String path) {
    return RESOURCE_METADATA_PATH.equals(path) || AUTHORIZATION_METADATA_PATH.equals(path) || isIssuerMetadataPath(path);
  }

  static boolean isIssuerMetadataPath(String path) {
    if (path.startsWith(AUTHORIZATION_METADATA_PATH)) {
      return isIssuerPath(path.substring(AUTHORIZATION_METADATA_PATH.length()));
    }
    return path.startsWith(RESOURCE_METADATA_BASE_PATH) && path.endsWith(MCP_PATH)
      && isIssuerPath(path.substring(RESOURCE_METADATA_BASE_PATH.length(), path.length() - MCP_PATH.length()));
  }

  /**
   * Applied to raw request URIs. Accepts the RFC 3986 path characters an issuer can contain, but no empty or dot-prefixed
   * segment, path parameter, or percent-encoded character that the servlet container would decode into a separator, a dot,
   * a path parameter or a control character, so a matching path cannot resolve elsewhere once normalized.
   */
  static boolean isIssuerPath(String path) {
    return path.startsWith("/") && Arrays.stream(path.substring(1).split("/", -1)).allMatch(McpOAuthDiscovery::isIssuerPathSegment);
  }

  static boolean isWellKnownPath(String path) {
    return path.startsWith(WELL_KNOWN_PREFIX);
  }

  static boolean isAuthorizationServerPath(String path) {
    return AUTHORIZATION_SERVER_PATHS.contains(path);
  }

  static boolean isMcpPath(String path) {
    return MCP_PATH.equals(path) || path.startsWith(MCP_PATH + "/");
  }

  private static boolean isIssuerPathSegment(String segment) {
    if (segment.isEmpty() || segment.charAt(0) == '.') {
      return false;
    }
    int index = 0;
    while (index < segment.length()) {
      char c = segment.charAt(index);
      if (c == '%') {
        if (!isSafePercentEncoding(segment, index)) {
          return false;
        }
        index += 3;
      } else if (isPathCharacter(c)) {
        index++;
      } else {
        return false;
      }
    }
    return true;
  }

  private static boolean isSafePercentEncoding(String segment, int index) {
    if (index + 2 >= segment.length()) {
      return false;
    }
    int high = Character.digit(segment.charAt(index + 1), 16);
    int low = Character.digit(segment.charAt(index + 2), 16);
    if (high < 0 || low < 0) {
      return false;
    }
    int decoded = high * 16 + low;
    return decoded >= 0x20 && decoded != 0x7f && "./\\;%".indexOf(decoded) < 0;
  }

  private static boolean isPathCharacter(char c) {
    return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || "-._~!$&'()*+,=:@".indexOf(c) >= 0;
  }
}

