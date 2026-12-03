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
package org.sonar.server.platform.web;

import com.google.common.annotations.VisibleForTesting;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;
import org.sonar.api.web.UrlPattern;
import org.sonar.server.authentication.McpOAuthDiscovery;
import org.sonar.server.platform.PlatformImpl;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Locale.ENGLISH;
import static java.util.Objects.requireNonNull;
import static org.apache.commons.io.IOUtils.write;
import static org.apache.commons.lang3.StringUtils.removeStart;
import static org.sonar.api.impl.ws.StaticResources.patterns;
import static org.sonarqube.ws.MediaTypes.HTML;

/**
 * This filter provide the HTML file that will be used to display every web pages.
 * The same file should be provided for any URLs except WS and static resources.
 */
public class WebPagesFilter implements Filter {

  private static final String CACHE_CONTROL_HEADER = "Cache-Control";
  private static final String CACHE_CONTROL_VALUE = "no-cache, no-store, must-revalidate";
  private static final List<String> NOT_FOUND_PREFIXES = List.of("/.well-known/", "/oauth2/");

  private static final UrlPattern URL_PATTERN = UrlPattern
    .builder()
    .excludes(patterns())
    .excludes("/api/v2/*")
    .excludes("/mcp/*", "/mcp")
    .excludes(McpOAuthDiscovery.AUTHORIZATION_SERVER_PATHS)
    .build();

  private final WebPagesCache webPagesCache;

  public WebPagesFilter() {
    this(PlatformImpl.getInstance().getContainer().getComponentByType(WebPagesCache.class));
  }

  @VisibleForTesting
  WebPagesFilter(WebPagesCache webPagesCache) {
    this.webPagesCache = webPagesCache;
  }

  @Override
  public void init(FilterConfig filterConfig) {
    webPagesCache.init(filterConfig.getServletContext());
  }

  @Override
  public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
    HttpServletRequest httpServletRequest = (HttpServletRequest) request;
    HttpServletResponse httpServletResponse = (HttpServletResponse) response;
    String path = removeStart(httpServletRequest.getRequestURI(), httpServletRequest.getContextPath());
    if (!URL_PATTERN.matches(path) || isMcpMetadataMapping(path)) {
      chain.doFilter(request, response);
      return;
    }
    httpServletResponse.setHeader(CACHE_CONTROL_HEADER, CACHE_CONTROL_VALUE);
    if (NOT_FOUND_PREFIXES.stream().anyMatch(path::startsWith)) {
      httpServletResponse.setStatus(HttpServletResponse.SC_NOT_FOUND);
      return;
    }
    httpServletResponse.setContentType(HTML);
    httpServletResponse.setCharacterEncoding(UTF_8.name().toLowerCase(ENGLISH));

    String htmlContent = requireNonNull(webPagesCache.getContent(path));
    write(htmlContent, httpServletResponse.getOutputStream(), UTF_8);
  }

  private static boolean isMcpMetadataMapping(String path) {
    return Stream.of(McpOAuthDiscovery.RESOURCE_METADATA_BASE_PATH, McpOAuthDiscovery.AUTHORIZATION_METADATA_PATH)
      .anyMatch(base -> path.equals(base) || path.startsWith(base + "/"));
  }

  @Override
  public void destroy() {
    // Nothing to do
  }
}

