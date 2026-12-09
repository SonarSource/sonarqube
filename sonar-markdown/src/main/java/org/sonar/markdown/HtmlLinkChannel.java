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
package org.sonar.markdown;

import org.sonar.channel.RegexChannel;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown interprets text in brackets followed by text in parentheses to generate documented links.
 *
 * E.g., the input [See documentation](http://docs.sonarsource.com/sonarqube/display/SONAR) will produce
 * {@literal<a href="http://docs.sonarsource.com/sonarqube/display/SONAR">}See documentation{@literal</a>}
 *
 * Only {@code http}, {@code https}, {@code mailto} and relative URLs are turned into links. Any other
 * scheme (e.g. {@code javascript:}, {@code data:}) is left as plain text.
 */
class HtmlLinkChannel extends RegexChannel<MarkdownOutput> {

  private static final String LINK_REGEX = "\\[([^\\]]+)\\]\\(([^\\)\\s]+)\\)";

  private static final Pattern LINK_PATTERN = Pattern.compile(LINK_REGEX);

  private static final Pattern SCHEME_PATTERN = Pattern.compile("^([a-zA-Z][a-zA-Z0-9+.\\-]*):");
  private static final Set<String> ALLOWED_SCHEMES = Set.of("http", "https", "mailto");

  public HtmlLinkChannel() {
    super(LINK_REGEX);
  }

  @Override
  protected void consume(CharSequence token, MarkdownOutput output) {
    Matcher matcher = LINK_PATTERN.matcher(token);
    // Initialize match groups
    matcher.matches();
    String content = matcher.group(1);
    String url = matcher.group(2);
    if (!isSafeUrl(url)) {
      // render as plain text (input has already been HTML-escaped)
      output.append(token.toString());
      return;
    }
    boolean isRelativeUrl = !url.contains("://");
    output.append("<a href=\"");
    output.append(url);
    output.append(isRelativeUrl ? "\">" : "\" target=\"_blank\" rel=\"noopener noreferrer\">");
    output.append(content);
    output.append("</a>");
  }

  /**
   * Allowlist: http, https, mailto and scheme-less (relative) URLs. URLs containing whitespace or control
   * characters are rejected, as browsers strip some of them (tab, CR, LF) when parsing the scheme
   * (e.g. "java\tscript:").
   */
  static boolean isSafeUrl(String url) {
    if (url.isEmpty() || url.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.isWhitespace(c) || Character.isSpaceChar(c))) {
      return false;
    }
    Matcher scheme = SCHEME_PATTERN.matcher(url);
    return !scheme.find() || ALLOWED_SCHEMES.contains(scheme.group(1).toLowerCase(Locale.ROOT));
  }
}
