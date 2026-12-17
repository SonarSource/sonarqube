package org.sonar.build

import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test as TestTask
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import static org.sonar.build.QaFixtures.registry
import static org.sonar.build.QaFixtures.registryJson

class QaRegistryTest {
  private static final String CORE_MODULE = ':it-core'
  private static final String LDAP_MODULE = ':it-ldap'
  private static final String CORE_NIGHTLY = 'CORE_NIGHTLY'
  /** The system property the QA tasks read their category from (-Dcategory). */
  private static final String CATEGORY_PROPERTY = 'category'

  @TempDir
  File rootDir

  @AfterEach
  void clearCategory() {
    System.clearProperty(CATEGORY_PROPERTY)
  }

  @Test
  void reads_modules_categories_matrix_jobs_skips_and_extracted_modules() {
    QaRegistry registry = registry()

    assert registry.modules.keySet() == [CORE_MODULE, LDAP_MODULE] as Set
    assert registry.modules[LDAP_MODULE].extraBuildTasks == [':plugins:ldap-plugin:jar']
    assert registry.categories.keySet() as List == ['CORE', CORE_NIGHTLY, 'LDAP']
    QaRegistry.Category nightly = registry.categories[CORE_NIGHTLY]
    assert nightly.excludeTests == ['org.it.nightly.Flaky*']
    assert nightly.reason == 'Too slow for pull requests.'
    assert registry.categories['LDAP'].tags == ['ldap']
    assert registry.categories['LDAP'].editions == []
    assert registry.matrixJobs == ['qa-postgres', 'qa-oracle-mssql']
    assert registry.allowedSkips.keySet() == ['ldap', 'qa-oracle-mssql'] as Set
    assert registry.extractedModules*.name == ['core']
    assert registry.extractedModules[0].testedAgainstServer
  }

  @Test
  void a_category_without_editions_has_null_editions_so_that_the_check_reports_it() {
    QaRegistry registry = QaRegistry.parse('{"categories": {"X": {"module": ":m"}}}')

    assert registry.categories['X'].editions == null
    assert registry.categories['X'].tests == []
  }

  @Test
  void the_build_task_compiles_the_source_set_of_the_tests() {
    QaRegistry registry = registry()

    assert registry.modules[CORE_MODULE].buildTask() == ':it-core:testClasses'
    assert registry.modules[LDAP_MODULE].buildTask() == ':it-ldap:bbtClasses'
  }

  @Test
  void the_category_of_a_qa_task_is_the_asked_one_when_the_module_runs_it() {
    QaRegistry registry = registry()

    assert registry.categoryFor(CORE_MODULE, CORE_NIGHTLY).name == CORE_NIGHTLY
    assert registry.categoryFor(CORE_MODULE, 'LDAP') == null
    assert registry.categoryFor(CORE_MODULE, null) == null
  }

  @Test
  void a_module_with_a_single_category_runs_all_its_tests_when_no_category_is_asked() {
    assert registry().categoryFor(LDAP_MODULE, null) == null
  }

  @Test
  void the_matrix_categories_of_a_schedule_follow_the_registry_order() {
    QaRegistry registry = registry()

    assert registry.matrixCategories('pr') == ['CORE']
    assert registry.matrixCategories('nightly') == ['CORE', CORE_NIGHTLY]
    assert registry.inMatrix(registry.categories['CORE'])
    assert !registry.inMatrix(registry.categories['LDAP'])
  }

  @Test
  void generates_the_matrix_lists() {
    Map<String, String> files = registry().generatedFiles()

    assert files['.github/ci-files/jobs-general.txt'] == 'CORE\n'
    assert files['.github/ci-files/jobs-nightly.txt'] == 'CORE\nCORE_NIGHTLY\n'
  }

  @Test
  void generates_the_gradle_tasks_of_each_category() {
    String script = registry().generatedFiles()['.github/ci-files/qa-category-tasks.sh']

    assert script.startsWith('#!/bin/bash\n# Generated from .github/ci-files/qa-registry.json')
    assert script.contains('  CORE|CORE_NIGHTLY)\n    BUILD_TASK=":it-core:testClasses"\n    TEST_TASK=":it-core:integrationTest" ;;\n')
    assert script.contains('  LDAP)\n    BUILD_TASK=":plugins:ldap-plugin:jar :it-ldap:bbtClasses"\n    TEST_TASK=":it-ldap:blackBoxTest" ;;\n')
    assert script.contains("  *)\n    echo \"::error::QA_CATEGORY='\${QA_CATEGORY:-}' is not registered in .github/ci-files/qa-registry.json\" >&2\n    exit 1 ;;\nesac\n")
  }

  @Test
  void generates_the_editions_of_each_category() {
    String script = registry().generatedFiles()['.github/ci-files/resolve-qa-editions.sh']

    assert script.contains('  CORE)\n    echo "artifact-de artifact-ee" ;;\n')
    assert script.contains('  CORE_NIGHTLY)\n    echo "artifact-ee" ;;\n')
    assert script.contains('  LDAP)\n    echo "" ;;\n')
    assert script.contains('  *)\n')
    assert script.contains('    echo "artifact-ce artifact-de artifact-ee artifact-lw artifact-dc" ;;\n')
  }

  @Test
  void groups_the_categories_with_the_same_editions_and_wraps_long_patterns() {
    List<String> names = (1..8).collect { "A_LONG_CATEGORY_NAME_NUMBER_$it".toString() }
    String categories = names.collect { "\"$it\": {\"module\": \":m\", \"editions\": [\"ce\"]}" }.join(', ')
    String script = QaRegistry.parse("{\"categories\": {$categories}}").generatedFiles()['.github/ci-files/resolve-qa-editions.sh']

    String pattern = script.substring(script.indexOf('  A_LONG'), script.indexOf(')\n    echo "artifact-ce"'))
    List<String> rows = pattern.split(/\| \\\n/) as List
    assert rows.size() > 1
    assert rows.every { it.length() <= 102 }
    assert rows.collect { it.trim() }.join('|').split(/\|/) as List == names
  }

  @Test
  void a_qa_task_runs_the_tests_of_the_asked_category() {
    TestTask task = qaTask(CORE_MODULE)
    System.setProperty(CATEGORY_PROPERTY, CORE_NIGHTLY)

    QaRegistry.selectTests(task)

    assert task.filter.includePatterns == ['org.it.nightly.*Suite'] as Set
    assert task.filter.excludePatterns == ['org.it.nightly.Flaky*'] as Set
  }

  @Test
  void a_qa_task_runs_all_its_tests_without_an_asked_category() {
    TestTask task = qaTask(LDAP_MODULE)

    QaRegistry.selectTests(task)

    assert task.filter.includePatterns.isEmpty()
    assert QaRegistry.junitTags(task.project) == []
  }

  @Test
  void a_qa_task_includes_the_junit_tags_of_the_asked_category() {
    TestTask task = qaTask(LDAP_MODULE)
    System.setProperty(CATEGORY_PROPERTY, 'LDAP')

    assert QaRegistry.junitTags(task.project) == ['ldap']
  }

  @Test
  void reloads_the_registry_when_its_file_changes() {
    File file = new File(rootDir, 'registry.json')
    file.text = '{"categories": {"A": {"module": ":m"}}}'
    assert QaRegistry.load(file).categories.keySet() == ['A'] as Set

    file.text = '{"categories": {"B": {"module": ":m"}}}'
    file.lastModified = file.lastModified() + 2000

    assert QaRegistry.load(file).categories.keySet() == ['B'] as Set
  }

  private TestTask qaTask(String path) {
    File registryFile = new File(rootDir, QaRegistry.PATH)
    registryFile.parentFile.mkdirs()
    registryFile.text = registryJson()
    Project root = ProjectBuilder.builder().withProjectDir(rootDir).build()
    Project project = ProjectBuilder.builder().withName(path.substring(1)).withParent(root).build()
    project.tasks.register('integrationTest', TestTask).get()
  }
}
