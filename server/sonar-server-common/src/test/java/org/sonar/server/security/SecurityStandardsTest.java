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
package org.sonar.server.security;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sonar.api.server.rule.RulesDefinition;
import org.sonar.api.server.rule.RulesDefinition.OwaspAsvsVersion;
import org.sonar.server.security.SecurityStandards.OwaspAsvs;
import org.sonar.server.security.SecurityStandards.PciDss;
import org.sonar.server.security.SecurityStandards.SQCategory;
import org.sonar.server.security.SecurityStandards.StigSupportedRequirement;
import org.sonar.server.security.SecurityStandards.VulnerabilityProbability;
import org.sonarsource.compliancereports.reports.CategoryTree;

import static java.util.Collections.emptySet;
import static java.util.Collections.singleton;
import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.sonar.server.security.SecurityStandards.CWES_BY_SQ_CATEGORY;
import static org.sonar.server.security.SecurityStandards.OWASP_ASVS_REQUIREMENTS_BY_LEVEL;
import static org.sonar.server.security.SecurityStandards.SQ_CATEGORY_KEYS_ORDERING;
import static org.sonar.server.security.SecurityStandards.UNKNOWN_STANDARD;
import static org.sonar.server.security.SecurityStandards.fromSecurityStandards;
import static org.sonar.server.security.SecurityStandards.getRequirementsForCategoryAndLevel;

class SecurityStandardsTest {
  private static final String CASA_REQUIREMENT_1_1_4 = "1.1.4";
  private static final String CWE_ID_1059 = "1059";
  private static final String CWE_STANDARD_PREFIX = "cwe:";
  private static final int UNSUPPORTED_LEVEL = 0;
  private static final int NO_LEVELS = 0;
  private static final int UNKNOWN_SCORE = 0;
  private static final int LOW_SCORE = 1;
  private static final int MEDIUM_SCORE = 2;
  private static final int HIGH_SCORE = 3;

  @AfterEach
  void clearCasaCategoryMappings() {
    SecurityStandards.resetCasaCategoriesByCwe();
  }

  @Test
  void cwe2025_hasExactlyTheMitreMembershipAndRanking() {
    assertThat(SecurityStandards.CWES_BY_CWE_TOP_25.get("2025")).containsExactly(
      "79", "89", "352", "862", "787", "22", "416", "125", "78", "94", "120", "434", "476",
      "121", "502", "122", "863", "20", "284", "200", "306", "918", "77", "639", "770");
    assertThat(SecurityStandards.CWES_BY_CWE_TOP_25.get("2024"))
      .contains("119", "190", "269", "287", "400", "798")
      .doesNotContain("120", "121", "122", "284", "639", "770");
  }

  @Test
  void fromSecurityStandards_from_empty_set_has_SQCategory_OTHERS() {
    SecurityStandards securityStandards = fromSecurityStandards(emptySet());

    assertThat(securityStandards.getStandards()).isEmpty();
    assertThat(securityStandards.getSqCategory()).isEqualTo(SQCategory.OTHERS);
    assertThat(securityStandards.getIgnoredSQCategories()).isEmpty();
  }

  @Test
  void fromSecurityStandards_from_empty_set_has_unkwown_cwe_standard() {
    SecurityStandards securityStandards = fromSecurityStandards(emptySet());

    assertThat(securityStandards.getStandards()).isEmpty();
    assertThat(securityStandards.getCwe()).containsOnly(UNKNOWN_STANDARD);
    assertThat(securityStandards.getCasa()).isEmpty();
  }

  @Test
  void fromSecurityStandards_from_empty_set_has_no_OwaspMobileTop10_standard() {
    SecurityStandards securityStandards = fromSecurityStandards(emptySet());

    assertThat(securityStandards.getStandards()).isEmpty();
    assertThat(securityStandards.getOwaspMobileTop10For2024()).isEmpty();
  }

  @Test
  void fromSecurityStandards_from_empty_set_has_no_OwaspTop10_standard() {
    SecurityStandards securityStandards = fromSecurityStandards(emptySet());

    assertThat(securityStandards.getStandards()).isEmpty();
    assertThat(securityStandards.getOwaspTop10()).isEmpty();
  }

  @Test
  void fromSecurityStandards_from_empty_set_has_no_SansTop25_standard() {
    SecurityStandards securityStandards = fromSecurityStandards(emptySet());

    assertThat(securityStandards.getStandards()).isEmpty();
    assertThat(securityStandards.getSansTop25()).isEmpty();
  }

  @Test
  void fromSecurityStandards_from_empty_set_has_no_CweTop25_standard() {
    SecurityStandards securityStandards = fromSecurityStandards(emptySet());

    assertThat(securityStandards.getStandards()).isEmpty();
    assertThat(securityStandards.getCweTop25()).isEmpty();
  }

  @Test
  void fromSecurityStandards_withCweTop25Cwe_returnsMatchingYears() {
    SecurityStandards securityStandards = fromSecurityStandards(singleton(CWE_STANDARD_PREFIX + "787"));

    assertThat(securityStandards.getCweTop25()).containsExactlyInAnyOrder("2021", "2022", "2023", "2024", "2025");
  }

  @Test
  void fromSecurityStandards_finds_SQCategory_from_any_if_the_mapped_CWE_standard() {
    CWES_BY_SQ_CATEGORY.forEach((sqCategory, cwes) -> {
      cwes.forEach(cwe -> {
        SecurityStandards securityStandards = fromSecurityStandards(singleton(CWE_STANDARD_PREFIX + cwe));

        assertThat(securityStandards.getSqCategory()).isEqualTo(sqCategory);
      });
    });
  }

  @Test
  void fromSecurityStandards_finds_SQCategory_from_multiple_of_the_mapped_CWE_standard() {
    CWES_BY_SQ_CATEGORY.forEach((sqCategory, cwes) -> {
      SecurityStandards securityStandards = fromSecurityStandards(cwes.stream().map(t -> CWE_STANDARD_PREFIX + t).collect(toSet()));

      assertThat(securityStandards.getSqCategory()).isEqualTo(sqCategory);
    });
  }

  @Test
  void fromSecurityStandards_whenStigStandardIsSet_shouldReturnExpectedCategories() {
    SecurityStandards securityStandards = fromSecurityStandards(singleton("stig-ASD_V5R3:V-222400"));
    assertThat(securityStandards.getStig(RulesDefinition.StigVersion.ASD_V5R3)).containsExactly("V-222400");
  }

  @Test
  void fromSecurityStandards_shouldReturnExpectedCasaBasedOnCweMapping() {
    SecurityStandards.resetCasaCategoriesByCwe();
    SecurityStandards securityStandards = fromSecurityStandards(Set.of(CWE_STANDARD_PREFIX + "326", CWE_STANDARD_PREFIX + "477"));
    assertThat(securityStandards.getCasa()).containsExactlyInAnyOrder("6.2.3", "1.14.6", "9.1.2", "6.2.7", "6.2.4");
  }

  @Test
  void fromSecurityStandards_withRegisteredCasaMappings_returnsMappedCategories() {
    SecurityStandards.setCasaCategoriesByCwe(Map.of(
      CWE_ID_1059, Set.of(CASA_REQUIREMENT_1_1_4),
      "613", Set.of("3.3.1", "3.3.3")));
    SecurityStandards securityStandards = fromSecurityStandards(Set.of(CWE_STANDARD_PREFIX + CWE_ID_1059, CWE_STANDARD_PREFIX + "613"));

    assertThat(securityStandards.getCasa()).containsExactlyInAnyOrder(CASA_REQUIREMENT_1_1_4, "3.3.1", "3.3.3");
  }

  @Test
  void fromSecurityStandards_withKnownStandards_returnsTheirCategories() {
    SecurityStandards securityStandards = fromSecurityStandards(Set.of(
      RulesDefinition.PciDssVersion.V3_2.prefix() + ":1",
      RulesDefinition.PciDssVersion.V4_0.prefix() + ":2",
      OwaspAsvsVersion.V4_0.prefix() + ":12",
      "owaspTop10-2021:a1"));

    assertThat(securityStandards.getPciDss32()).containsExactly("1");
    assertThat(securityStandards.getPciDss40()).containsExactly("2");
    assertThat(securityStandards.getOwaspAsvs40()).containsExactly("12");
    assertThat(securityStandards.getOwaspTop10For2021()).containsExactly("a1");
  }

  @Test
  void vulnerabilityProbability_byScore_returnsMatchingProbability() {
    assertThat(VulnerabilityProbability.byScore(null)).isEmpty();
    assertThat(VulnerabilityProbability.byScore(UNKNOWN_SCORE)).isEmpty();
    assertThat(VulnerabilityProbability.byScore(LOW_SCORE)).contains(VulnerabilityProbability.LOW);
    assertThat(VulnerabilityProbability.byScore(MEDIUM_SCORE)).contains(VulnerabilityProbability.MEDIUM);
    assertThat(VulnerabilityProbability.byScore(HIGH_SCORE)).contains(VulnerabilityProbability.HIGH);
    assertThat(VulnerabilityProbability.HIGH.getScore()).isEqualTo(HIGH_SCORE);
    assertThat(SQCategory.SQL_INJECTION.getVulnerability()).isEqualTo(VulnerabilityProbability.HIGH);
  }

  @Test
  void sqCategory_fromKey_handlesKnownUnknownAndNullKeys() {
    assertThat(SQCategory.fromKey("sql-injection")).contains(SQCategory.SQL_INJECTION);
    assertThat(SQCategory.fromKey("unknown-category")).isEmpty();
    assertThat(SQCategory.fromKey(null)).isEmpty();
  }

  @Test
  void requireCasaMetadata_rejectsMissingMetadata() {
    assertThatThrownBy(() -> SecurityStandards.requireCasaMetadata(null))
      .isInstanceOf(IllegalStateException.class)
      .hasMessage("CASA report metadata is missing");
  }

  @Test
  void buildCategoriesByCwe_stopsAtCircularCategoryTreeNode() {
    Set<CategoryTree.CategoryTreeNode> children = Collections.newSetFromMap(new IdentityHashMap<>());
    var node = new CategoryTree.CategoryTreeNode(CASA_REQUIREMENT_1_1_4, Set.of(), children, null, false, NO_LEVELS, null, Set.of(CWE_ID_1059));
    children.add(node);
    Set<CategoryTree.CategoryTreeNode> roots = Collections.newSetFromMap(new IdentityHashMap<>());
    roots.add(node);

    assertThat(SecurityStandards.buildCategoriesByCwe(roots)).containsEntry(CWE_ID_1059, Set.of(CASA_REQUIREMENT_1_1_4));
  }

  @Test
  void buildCategoriesByCwe_parentWithoutCwes_collectsChildCwes() {
    var child = new CategoryTree.CategoryTreeNode(CASA_REQUIREMENT_1_1_4, Set.of(), Set.of(), null, false, NO_LEVELS, null, Set.of(CWE_ID_1059));
    var parent = new CategoryTree.CategoryTreeNode("1", Set.of(), Set.of(child), null, false, NO_LEVELS, null, null);

    assertThat(SecurityStandards.buildCategoriesByCwe(Set.of(parent))).containsEntry(CWE_ID_1059, Set.of(CASA_REQUIREMENT_1_1_4));
  }

  @Test
  void fromSecurityStandards_finds_SQCategory_first_in_order_when_CWEs_map_to_multiple_SQCategories() {
    EnumSet<SQCategory> sqCategories = EnumSet.allOf(SQCategory.class);
    sqCategories.remove(SQCategory.OTHERS);

    while (!sqCategories.isEmpty()) {
      SQCategory expected = sqCategories.stream().min(SQ_CATEGORY_KEYS_ORDERING.onResultOf(SQCategory::getKey)).get();
      SQCategory[] expectedIgnored = sqCategories.stream().filter(t -> t != expected).toArray(SQCategory[]::new);

      Set<String> cwes = sqCategories.stream()
        .flatMap(t -> CWES_BY_SQ_CATEGORY.get(t).stream().map(e -> CWE_STANDARD_PREFIX + e))
        .collect(toSet());
      SecurityStandards securityStandards = fromSecurityStandards(cwes);

      assertThat(securityStandards.getSqCategory()).isEqualTo(expected);
      assertThat(securityStandards.getIgnoredSQCategories()).containsOnly(expectedIgnored);

      sqCategories.remove(expected);
    }
  }

  @Test
  void sq_category_keys_ordering_supports_malicious_dependencies() {
    assertThatCode(() -> SQ_CATEGORY_KEYS_ORDERING.compare(SQCategory.MALICIOUS_DEPENDENCIES.getKey(), SQCategory.OTHERS.getKey()))
      .doesNotThrowAnyException();
  }

  @Test
  void pciDss_categories_check() {
    List<String> pciDssCategories = Arrays.stream(PciDss.values()).map(PciDss::category).toList();

    assertThat(pciDssCategories).hasSize(12).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12");
  }

  @Test
  void owaspAsvs_categories_check() {
    List<String> owaspAsvsCategories = Arrays.stream(OwaspAsvs.values()).map(OwaspAsvs::category).toList();

    assertThat(owaspAsvsCategories).hasSize(14).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14");
  }

  @Test
  void owaspAsvs40_requirements_distribution_by_level_check() {
    assertTrue(OWASP_ASVS_REQUIREMENTS_BY_LEVEL.containsKey(OwaspAsvsVersion.V4_0));
    assertTrue(OWASP_ASVS_REQUIREMENTS_BY_LEVEL.get(OwaspAsvsVersion.V4_0).containsKey(1));
    assertTrue(OWASP_ASVS_REQUIREMENTS_BY_LEVEL.get(OwaspAsvsVersion.V4_0).containsKey(2));
    assertTrue(OWASP_ASVS_REQUIREMENTS_BY_LEVEL.get(OwaspAsvsVersion.V4_0).containsKey(3));
    assertEquals(135, OWASP_ASVS_REQUIREMENTS_BY_LEVEL.get(OwaspAsvsVersion.V4_0).get(1).size());
    assertEquals(266, OWASP_ASVS_REQUIREMENTS_BY_LEVEL.get(OwaspAsvsVersion.V4_0).get(2).size());
    assertEquals(286, OWASP_ASVS_REQUIREMENTS_BY_LEVEL.get(OwaspAsvsVersion.V4_0).get(3).size());
  }

  @Test
  void getRequirementsForCategoryAndLevel_withUnsupportedLevel_returnsEmpty() {
    assertThat(getRequirementsForCategoryAndLevel(OwaspAsvs.C2, UNSUPPORTED_LEVEL)).isEmpty();
  }

  @Test
  void owaspAsvs40_requirements_by_category_and_level_check() {
    assertEquals(0, getRequirementsForCategoryAndLevel(OwaspAsvs.C1, 1).size());
    assertEquals(31, getRequirementsForCategoryAndLevel(OwaspAsvs.C2, 1).size());
    assertEquals(12, getRequirementsForCategoryAndLevel(OwaspAsvs.C3, 1).size());
    assertEquals(9, getRequirementsForCategoryAndLevel(OwaspAsvs.C4, 1).size());
    assertEquals(27, getRequirementsForCategoryAndLevel(OwaspAsvs.C5, 1).size());
    assertEquals(1, getRequirementsForCategoryAndLevel(OwaspAsvs.C6, 1).size());
    assertEquals(3, getRequirementsForCategoryAndLevel(OwaspAsvs.C7, 1).size());
    assertEquals(7, getRequirementsForCategoryAndLevel(OwaspAsvs.C8, 1).size());
    assertEquals(3, getRequirementsForCategoryAndLevel(OwaspAsvs.C9, 1).size());
    assertEquals(3, getRequirementsForCategoryAndLevel(OwaspAsvs.C10, 1).size());
    assertEquals(5, getRequirementsForCategoryAndLevel(OwaspAsvs.C11, 1).size());
    assertEquals(11, getRequirementsForCategoryAndLevel(OwaspAsvs.C12, 1).size());
    assertEquals(7, getRequirementsForCategoryAndLevel(OwaspAsvs.C13, 1).size());
    assertEquals(16, getRequirementsForCategoryAndLevel(OwaspAsvs.C14, 1).size());
  }


  @Test
  void StigSupportedRequirement_values_shouldReturnAllValues() {
    Set<String> requirements = Arrays.stream(StigSupportedRequirement.values())
      .map(StigSupportedRequirement::getRequirement)
      .collect(toSet());

    assertThat(requirements).isNotEmpty().allSatisfy(e -> assertThat(e).startsWith("V-"));
  }
}
