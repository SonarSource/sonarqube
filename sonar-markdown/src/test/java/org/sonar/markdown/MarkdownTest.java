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

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class MarkdownTest {

  @Test
  public void shouldDecorateAbsoluteUrl() {
    assertThat(Markdown.convertToHtml("http://google.com"))
        .isEqualTo("<a href=\"http://google.com\" target=\"_blank\" rel=\"noopener noreferrer\">http://google.com</a>");
  }

  @Test
  public void shouldDecorateRelativeUrl() {
    assertThat(Markdown.convertToHtml("[Google](/google/com)"))
      .isEqualTo("<a href=\"/google/com\">Google</a>");
  }

  @Test
  public void shouldDecorateLinkWithAllowedSchemesAndRelativeUrls() {
    assertThat(Markdown.convertToHtml("[a](https://sonarsource.com)"))
      .isEqualTo("<a href=\"https://sonarsource.com\" target=\"_blank\" rel=\"noopener noreferrer\">a</a>");
    assertThat(Markdown.convertToHtml("[a](HTTP://sonarsource.com)"))
      .isEqualTo("<a href=\"HTTP://sonarsource.com\" target=\"_blank\" rel=\"noopener noreferrer\">a</a>");
    assertThat(Markdown.convertToHtml("[a](mailto:info@sonarsource.com)")).isEqualTo("<a href=\"mailto:info@sonarsource.com\">a</a>");
    assertThat(Markdown.convertToHtml("[a](/issues?id=foo:bar)")).isEqualTo("<a href=\"/issues?id=foo:bar\">a</a>");
    assertThat(Markdown.convertToHtml("[a](#anchor)")).isEqualTo("<a href=\"#anchor\">a</a>");
    assertThat(Markdown.convertToHtml("[a](page.html)")).isEqualTo("<a href=\"page.html\">a</a>");
  }

  @Test
  public void shouldNotDecorateLinkWithDangerousScheme() {
    assertThat(Markdown.convertToHtml("qzx9c [click me](javascript:alert`document.domain`)"))
      .isEqualTo("qzx9c [click me](javascript:alert`document.domain`)");
    assertThat(Markdown.convertToHtml("[x](JaVaScRiPt:alert`1`)")).doesNotContain("<a ").doesNotContain("href");
    assertThat(Markdown.convertToHtml("[x](java\tscript:alert`1`)")).doesNotContain("<a ").doesNotContain("href");
    assertThat(Markdown.convertToHtml("[x](java\nscript:alert`1`)")).doesNotContain("<a ").doesNotContain("href");
    assertThat(Markdown.convertToHtml("[x]( javascript:alert`1`)")).doesNotContain("<a ").doesNotContain("href");
    assertThat(Markdown.convertToHtml("[x](\u0001javascript:alert`1`)")).doesNotContain("<a ").doesNotContain("href");
    assertThat(Markdown.convertToHtml("[x](data:text/html;base64,PHNjcmlwdD4=)")).doesNotContain("<a ").doesNotContain("href");
    assertThat(Markdown.convertToHtml("[x](vbscript:msgbox`1`)")).doesNotContain("<a ").doesNotContain("href");
    // HTML entities are escaped beforehand, so they cannot be used to smuggle a scheme: the browser sees a relative URL
    assertThat(Markdown.convertToHtml("[x](&#106;avascript:alert`1`)")).contains("href=\"&amp;#106;avascript:");
    assertThat(Markdown.convertToHtml("[x](java\u00a0script:alert`1`)")).contains("href=\"java&nbsp;script:");
  }

  @Test
  public void shouldKeepFormattingBracketAndParenthesisTextThatIsNotALink() {
    assertThat(Markdown.convertToHtml("[note](see below)\n*bold* http://google.com"))
      .isEqualTo("[note](see below)<br/><strong>bold</strong> <a href=\"http://google.com\" target=\"_blank\" rel=\"noopener noreferrer\">http://google.com</a>");
  }

  @Test
  public void shouldDecorateDocumentedLink() {
    assertThat(Markdown.convertToHtml("For more details, please [check online documentation](http://docs.sonarsource.com/sonarqube/display/SONAR)."))
        .isEqualTo("For more details, please <a href=\"http://docs.sonarsource.com/sonarqube/display/SONAR\" target=\"_blank\" rel=\"noopener noreferrer\">check online documentation</a>.");
  }

  @Test
  public void shouldDecorateEndOfLine() {
    assertThat(Markdown.convertToHtml("1\r2\r\n3\n")).isEqualTo("1<br/>2<br/>3<br/>");
  }

  @Test
  public void shouldDecorateUnorderedList() {
    assertThat(Markdown.convertToHtml("  * one\r* two\r\n* three\n * \n *five"))
        .isEqualTo("<ul><li>one</li>\r<li>two</li>\r\n<li>three</li>\n<li> </li>\n</ul> *five");
    assertThat(Markdown.convertToHtml("  * one\r* two")).isEqualTo("<ul><li>one</li>\r<li>two</li></ul>");
    assertThat(Markdown.convertToHtml("* \r*")).isEqualTo("<ul><li> </li>\r</ul>*");
  }

  @Test
  public void shouldDecorateOrderedList() {
    assertThat(Markdown.convertToHtml("  1. one\r1. two\r\n1. three\n 1. \n 1.five"))
        .isEqualTo("<ol><li>one</li>\r<li>two</li>\r\n<li>three</li>\n<li> </li>\n</ol> 1.five");
    assertThat(Markdown.convertToHtml("  1. one\r1. two")).isEqualTo("<ol><li>one</li>\r<li>two</li></ol>");
    assertThat(Markdown.convertToHtml("1. \r1.")).isEqualTo("<ol><li> </li>\r</ol>1.");
  }

  @Test
  public void shouldDecorateHeadings() {
    assertThat(Markdown.convertToHtml("  = Top\r== Sub\r\n=== Sub sub\n ==== \n ===== five\n============ max"))
        .isEqualTo("<h1>Top</h1><h2>Sub</h2><h3>Sub sub</h3><h4></h4><h5>five</h5><h6>max</h6>");
  }

  @Test
  public void shouldDecorateBlockquote() {
    assertThat(Markdown.convertToHtml("> Yesterday <br/> it worked\n> Today it is not working\r\n> Software is like that\r"))
        .isEqualTo("<blockquote>Yesterday &lt;br/&gt; it worked<br/>\nToday it is not working<br/>\r\nSoftware is like that<br/>\r</blockquote>");
    assertThat(Markdown.convertToHtml("HTML elements should <em>not</em> be quoted!"))
        .isEqualTo("HTML elements should &lt;em&gt;not&lt;/em&gt; be quoted!");
  }

  @Test
  public void shouldDecorateMixedOrderedAndUnorderedList() {
    assertThat(Markdown.convertToHtml("  1. one\r* two\r\n1. three\n * \n 1.five"))
        .isEqualTo("<ol><li>one</li>\r</ol><ul><li>two</li>\r\n</ul><ol><li>three</li>\n</ol><ul><li> </li>\n</ul> 1.five");
  }

  @Test
  public void shouldDecorateCode() {
    assertThat(Markdown.convertToHtml("This is a ``line of code``")).isEqualTo("This is a <code>line of code</code>");
    assertThat(Markdown.convertToHtml("This is not a ``line of code")).isEqualTo("This is not a ``line of code");
  }

  @Test
  public void shouldDecorateMultipleLineCode() {
    assertThat(Markdown.convertToHtml("This is a ``\nline of code\nOn multiple lines\n``")).isEqualTo("This is a <pre><code>line of code\nOn multiple lines</code></pre>");
    assertThat(Markdown.convertToHtml("This is not a ``line of code\nOn multiple lines``")).isEqualTo("This is not a ``line of code<br/>On multiple lines``");
    assertThat(Markdown.convertToHtml("This is not a ``line of code\nOn multiple lines")).isEqualTo("This is not a ``line of code<br/>On multiple lines");
  }

  @Test
  public void shouldDecorateMultipleLineCodeWithLanguageSpecified() {
    assertThat(Markdown.convertToHtml("This is a ``java\nline of code\nOn multiple lines\n``")).isEqualTo("This is a <pre lang=\"java\"><code>line of code\nOn multiple lines</code></pre>");
    assertThat(Markdown.convertToHtml("This is not a ``java line of code\nOn multiple lines``")).isEqualTo("This is not a ``java line of code<br/>On multiple lines``");
    assertThat(Markdown.convertToHtml("This is not a ``java \nline of code\nOn multiple lines``")).isEqualTo("This is not a ``java <br/>line of code<br/>On multiple lines``");
  }

  @Test
  public void shouldEmphasisText() {
    assertThat(Markdown.convertToHtml("This is *Sparta !!!*")).isEqualTo("This is <strong>Sparta !!!</strong>");
    assertThat(Markdown.convertToHtml("This is *A*")).isEqualTo("This is <strong>A</strong>");
    assertThat(Markdown.convertToHtml("This should not be * \n emphasized")).isEqualTo("This should not be * <br/> emphasized");
    assertThat(Markdown.convertToHtml("This is *very* very *important*")).isEqualTo("This is <strong>very</strong> very <strong>important</strong>");
    assertThat(Markdown.convertToHtml("Not * emphasized * because of whitespaces")).isEqualTo("Not * emphasized * because of whitespaces");
    assertThat(Markdown.convertToHtml("Not *emphasized * because of whitespace")).isEqualTo("Not *emphasized * because of whitespace");
    assertThat(Markdown.convertToHtml("Not * emphasized* because of whitespace")).isEqualTo("Not * emphasized* because of whitespace");
    assertThat(Markdown.convertToHtml("emphasized*inside*word")).isEqualTo("emphasized<strong>inside</strong>word");
    assertThat(Markdown.convertToHtml("*Emphasize many words*")).isEqualTo("<strong>Emphasize many words</strong>");
  }

  @Test
  public void shouldNotChangeAnythingInTheText() {
    assertThat(Markdown.convertToHtml("My text is $123 ''")).isEqualTo("My text is $123 ''");
  }

  @Test
  public void shouldSupportEmptyQuoteLineWithAndWithoutLeadingSpace() {
    assertThat(Markdown.convertToHtml("""
        >just some quotation without leading space
        > 
        >
        > continue quotation"""
    )).isEqualTo("""
        <blockquote>just some quotation without leading space<br/>
        <br/>
        <br/>
        continue quotation<br/></blockquote>""");
  }

  @Test
  public void shouldConvertSingleGreaterThanChar() {
    assertThat(Markdown.convertToHtml(">")).isEqualTo("<blockquote><br/></blockquote>");
  }

}
