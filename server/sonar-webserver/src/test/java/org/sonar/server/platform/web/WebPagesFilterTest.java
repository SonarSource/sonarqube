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

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_MOCKS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

public class WebPagesFilterTest {

  private static final String TEST_CONTEXT = "/sonarqube";

  private ServletContext servletContext = mock(ServletContext.class, RETURNS_MOCKS);
  private WebPagesCache webPagesCache = mock(WebPagesCache.class);

  private HttpServletRequest request = mock(HttpServletRequest.class);
  private HttpServletResponse response = mock(HttpServletResponse.class);
  private FilterChain chain = mock(FilterChain.class);

  private WebPagesFilter underTest = new WebPagesFilter(webPagesCache);

  @Before
  public void setUp() {
    when(servletContext.getContextPath()).thenReturn(TEST_CONTEXT);
  }

  @Test
  public void return_web_page_content() throws Exception {
    String path = "/index.html";
    when(webPagesCache.getContent(path)).thenReturn("test");
    when(request.getRequestURI()).thenReturn(path);
    when(request.getContextPath()).thenReturn(TEST_CONTEXT);
    StringOutputStream outputStream = new StringOutputStream();
    when(response.getOutputStream()).thenReturn(outputStream);

    underTest.doFilter(request, response, chain);

    verify(response).setContentType("text/html");
    verify(response).setCharacterEncoding("utf-8");
    verify(response).setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
    assertThat(outputStream).hasToString("test");
  }

  @Test
  public void does_nothing_when_static_resource() throws Exception{
    when(request.getRequestURI()).thenReturn("/static");
    when(request.getContextPath()).thenReturn(TEST_CONTEXT);

    underTest.doFilter(request, response, chain);

    verify(chain).doFilter(request, response);
    verifyNoInteractions(webPagesCache);
  }

  @Test
  public void oauth_metadata_is_not_served_as_html() throws Exception {
    java.util.List<String> paths = java.util.List.of("/.well-known/oauth-protected-resource/mcp", "/.well-known/oauth-authorization-server",
      "/.well-known/oauth-authorization-server/sonarqube", "/.well-known/oauth-protected-resource/sonarqube/mcp",
      "/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/sonarqube",
      "/.well-known/oauth-authorization-server/", "/.well-known/oauth-authorization-server//sonarqube");
    for (String path : paths) {
      when(request.getRequestURI()).thenReturn(TEST_CONTEXT + path);
      when(request.getContextPath()).thenReturn(TEST_CONTEXT);
      underTest.doFilter(request, response, chain);
    }
    verify(chain, times(paths.size())).doFilter(request, response);
    verifyNoInteractions(webPagesCache, response);
  }

  @Test
  public void oauth_authorization_server_endpoints_are_not_served_as_html() throws Exception {
    for (String path : java.util.List.of("/oauth2/authorize", "/oauth2/token")) {
      when(request.getRequestURI()).thenReturn(TEST_CONTEXT + path);
      when(request.getContextPath()).thenReturn(TEST_CONTEXT);
      underTest.doFilter(request, response, chain);
    }
    verify(chain, times(2)).doFilter(request, response);
    verifyNoInteractions(webPagesCache, response);
  }

  @Test
  public void unknown_oauth_paths_return_not_found_without_html_body() throws Exception {
    for (String path : java.util.List.of("/.well-known/openid-configuration", "/.well-known/unknown", "/oauth2/register", "/oauth2/unknown",
      "/.well-known/oauth-protected-resourcefoo", "/.well-known/oauth-authorization-serverfoo")) {
      HttpServletRequest unknownPathRequest = mock(HttpServletRequest.class);
      HttpServletResponse unknownPathResponse = mock(HttpServletResponse.class);
      when(unknownPathRequest.getRequestURI()).thenReturn(TEST_CONTEXT + path);
      when(unknownPathRequest.getContextPath()).thenReturn(TEST_CONTEXT);

      underTest.doFilter(unknownPathRequest, unknownPathResponse, chain);

      verify(unknownPathResponse).setHeader("Cache-Control", "no-cache, no-store, must-revalidate");
      verify(unknownPathResponse).setStatus(404);
      verifyNoMoreInteractions(unknownPathResponse);
    }
    verifyNoInteractions(chain, webPagesCache);
  }

  static class StringOutputStream extends ServletOutputStream {
    private final StringBuilder buf = new StringBuilder();

    StringOutputStream() {
    }

    @Override
    public boolean isReady() {
      return false;
    }

    @Override
    public void setWriteListener(WriteListener listener) {
      // no-op, this stream does not support async write listeners
    }

    @Override
    public void write(byte[] b) {
      this.buf.append(new String(b));
    }

    @Override
    public void write(byte[] b, int off, int len) {
      this.buf.append(new String(b, off, len));
    }

    public void write(int b) {
      byte[] bytes = {(byte) b};
      this.buf.append(new String(bytes));
    }

    public String toString() {
      return this.buf.toString();
    }
  }
}

