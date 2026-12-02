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
package org.sonar.server.qualityprofile.builtin.sonarwayvariants;

import java.util.List;
import org.junit.Test;
import org.sonar.api.rule.RuleKey;

import static org.assertj.core.api.Assertions.assertThat;

public class ForceIncludedArchitectureRulesTest {

  private static final List<String> REPOSITORIES = List.of("javaarchitecture", "jsarchitecture", "tsarchitecture", "csharparchitecture", "pythonarchitecture");
  private static final List<String> RULES = List.of("S9463", "S7788", "S8487", "S7789", "S8464", "S8484", "S8483", "S8134");

  @Test
  public void core_force_includes_every_architecture_rule_of_every_language() {
    assertThat(SonarWayCoreProfileDefinition.FORCE_INCLUDED_RULE_KEYS)
      .hasSize(REPOSITORIES.size() * RULES.size())
      .containsAll(REPOSITORIES.stream().flatMap(repo -> RULES.stream().map(rule -> RuleKey.of(repo, rule))).toList());
  }

  @Test
  public void extended_force_includes_the_same_architecture_rules_as_core() {
    assertThat(SonarWayExtendedProfileDefinition.FORCE_INCLUDED_RULE_KEYS)
      .isEqualTo(SonarWayCoreProfileDefinition.FORCE_INCLUDED_RULE_KEYS);
  }
}
