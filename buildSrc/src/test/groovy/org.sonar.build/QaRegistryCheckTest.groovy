package org.sonar.build

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test as TestTask
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import static org.junit.jupiter.api.Assertions.assertThrows
import static org.sonar.build.QaFixtures.ciBuildYaml
import static org.sonar.build.QaFixtures.registry
import static org.sonar.build.QaFixtures.registryJson
import static org.sonar.build.QaFixtures.workflow
import static org.sonar.build.QaFixtures.workflowReplacing
import static org.sonar.build.QaRegistry.FULL_QA
import static org.sonar.build.QaRegistry.NIGHTLY
import static org.sonar.build.QaRegistry.PR

class QaRegistryCheckTest {
  private static final String ORACLE_MATRIX = '        DB_VENDOR: [ Oracle, Mssql ]\n'
  private static final String LDAP_WITH = '      QA_CATEGORY: LDAP\n      DB_VENDOR: Postgres\n'
  private static final String POSTGRES_JOB = 'qa-postgres'
  private static final String CORE_MODULE = ':it-core'
  private static final String LDAP_MODULE = ':it-ldap'
  private static final String INTEGRATION_TEST = 'integrationTest'
  private static final String BLACK_BOX_TEST = 'blackBoxTest'
  private static final String CORE_SUITES = 'org.it.core.*Suite'
  private static final String CORE_SUITE = 'org.it.core.CoreSuite'
  private static final String A_SUITE = 'org.a.ASuite'

  @TempDir
  File rootDir

  @Test
  void the_fixtures_agree() {
    List<String> violations = []

    QaRegistryCheck.checkCategories(registry(), violations)
    QaRegistryCheck.checkSchedule(registry(), workflow(), violations)
    QaRegistryCheck.checkGate(registry(), workflow(), violations)

    assert violations == []
  }

  // Categories

  @Test
  void a_category_runs_a_registered_module() {
    assert categoryViolations { it.module = ':unknown' } == ["Category CORE runs module ':unknown', which is not a module of the registry."]
  }

  @Test
  void a_category_has_an_owner() {
    assert categoryViolations { it.owner = ' ' } == ['Category CORE has no owner.']
  }

  @Test
  void a_category_selects_tests_by_name_or_by_tag() {
    assert categoryViolations { it.tests = [] } == ["Category CORE selects no tests: give it 'tests' patterns or JUnit 'tags'."]
  }

  @Test
  void a_category_lists_known_editions() {
    assert categoryViolations { it.editions = null } == ["Category CORE has no 'editions' (use [] when it starts no Orchestrator)."]
    assert categoryViolations { it.editions = ['ee', 'xe'] } == ['Category CORE has unknown editions [xe], expected some of [ce, de, ee, lw, dc].']
  }

  @Test
  void a_category_lists_known_schedules_and_databases() {
    assert categoryViolations { it.schedules = [PR, FULL_QA, NIGHTLY, 'weekly'] } ==
      ['Category CORE has unknown schedules [weekly], expected some of [pr, pr-paths, full-qa, nightly].']
    assert categoryViolations { it.databases = ['postgres', 'db2'] } == ['Category CORE has unknown databases [db2], expected some of [postgres, oracle, mssql, h2].']
  }

  @Test
  void a_category_missing_a_schedule_gives_a_reason() {
    assert categoryViolations { it.schedules = [NIGHTLY] } == ["Category CORE does not run on every schedule [pr, full-qa, nightly] but gives no 'reason'."]
  }

  // Schedule: the jobs, schedules and databases of ci-build.yml

  @Test
  void the_matrix_jobs_are_the_jobs_running_the_qa_jobs_matrix() {
    QaRegistry registry = registry()
    registry.matrixJobs = [POSTGRES_JOB]

    assert scheduleViolations(registry, workflow()) ==
      ["'matrixJobs' is [qa-postgres] but the jobs of ci-build.yml running the QA_JOBS matrix are [qa-oracle-mssql, qa-postgres]."]
  }

  @Test
  void a_category_is_run_by_a_job() {
    QaRegistry registry = registry()
    registry.categories['OTHER'] = new QaRegistry.Category(name: 'OTHER', module: CORE_MODULE, jobs: ['other'])

    assert scheduleViolations(registry, workflow()) ==
      ['Category OTHER is run by no job of ci-build.yml: add it to the general QA matrix (qa-postgres, qa-oracle-mssql) or to a dedicated job.']
  }

  @Test
  void a_category_declares_the_jobs_schedules_and_databases_ci_runs_it_with() {
    QaRegistry registry = registry()
    registry.categories['CORE'].jobs = [POSTGRES_JOB]
    registry.categories['CORE'].databases = ['postgres']
    registry.categories['LDAP'].schedules = [PR, FULL_QA, NIGHTLY]

    assert scheduleViolations(registry, workflow()) == [
      'Category CORE declares jobs [qa-postgres] but ci-build.yml runs it with [qa-oracle-mssql, qa-postgres].',
      'Category CORE declares databases [postgres] but ci-build.yml runs it with [mssql, oracle, postgres].',
      'Category LDAP declares schedules [full-qa, nightly, pr] but ci-build.yml runs it with [full-qa, nightly, pr-paths].',
    ]
  }

  @Test
  void a_qa_job_has_a_condition_the_check_can_schedule() {
    CiBuildWorkflow workflow = workflowReplacing("IS_LDAP_JOB_NEEDED == 'true'", "IS_LDAP_JOB_NEEDED == 'true' || github.event_name == 'push'")

    assert scheduleViolations(registry(), workflow) == [
      "QA job ldap has the condition 'needs.env-variables.outputs.IS_LDAP_JOB_NEEDED == 'true' || github.event_name == 'push'', which the registry check does not know how to schedule.",
      'Category LDAP is run by no job of ci-build.yml: add it to the general QA matrix (qa-postgres, qa-oracle-mssql) or to a dedicated job.',
    ]
  }

  @Test
  void a_qa_job_passes_a_registered_category_and_a_database() {
    assert scheduleViolations(registry(), workflowReplacing(LDAP_WITH, '      QA_CATEGORY: LDAP\n')).first() ==
      'QA job ldap passes no DB_VENDOR to ci-qa.yml, so its database is unknown.'
    assert scheduleViolations(registry(), workflowReplacing(LDAP_WITH, '      DB_VENDOR: Postgres\n')).first() ==
      'QA job ldap passes no QA_CATEGORY to ci-qa.yml.'
    assert scheduleViolations(registry(), workflowReplacing(LDAP_WITH, '      QA_CATEGORY: OTHER\n      DB_VENDOR: Postgres\n')).first() ==
      'QA job ldap runs category OTHER, which is not registered.'
  }

  @Test
  void a_matrix_exclusion_of_a_category_and_a_database_drops_that_combination() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        exclude:\n          - DB_VENDOR: Oracle\n            QA_CATEGORY: CORE\n')

    assert scheduleViolations(registry(), workflow) ==
      ['Category CORE declares databases [mssql, oracle, postgres] but ci-build.yml runs it with [mssql, postgres].']
  }

  @Test
  void a_matrix_exclusion_of_a_database_drops_it_for_every_category() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        exclude:\n          - DB_VENDOR: Mssql\n')

    assert scheduleViolations(registry(), workflow) == [
      'Category CORE declares databases [mssql, oracle, postgres] but ci-build.yml runs it with [oracle, postgres].',
      'Category CORE_NIGHTLY declares databases [mssql, oracle, postgres] but ci-build.yml runs it with [oracle, postgres].',
    ]
  }

  @Test
  void a_matrix_exclusion_of_a_category_drops_it_on_every_database() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        exclude:\n          - QA_CATEGORY: CORE_NIGHTLY\n')

    assert scheduleViolations(registry(), workflow) == [
      'Category CORE_NIGHTLY declares jobs [qa-oracle-mssql, qa-postgres] but ci-build.yml runs it with [qa-postgres].',
      'Category CORE_NIGHTLY declares databases [mssql, oracle, postgres] but ci-build.yml runs it with [postgres].',
    ]
  }

  @Test
  void a_matrix_exclusion_names_a_registered_category() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        exclude:\n          - DB_VENDOR: Oracle\n            QA_CATEGORY: GONE\n')

    assert scheduleViolations(registry(), workflow) == ['QA job qa-oracle-mssql excludes category GONE, which is not registered. Remove the exclusion.']
  }

  @Test
  void a_matrix_exclusion_is_on_the_category_and_the_database_only() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        exclude:\n          - DB_VENDOR: Oracle\n            JAVA_VERSION: 25\n')

    assert scheduleViolations(registry(), workflow).first() ==
      'QA job qa-oracle-mssql has a matrix exclusion on other keys than QA_CATEGORY and DB_VENDOR, which the registry check ' +
      'cannot follow: [DB_VENDOR:Oracle, JAVA_VERSION:25]. Exclude on QA_CATEGORY and DB_VENDOR only.'
  }

  @Test
  void a_matrix_exclusion_is_readable() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        exclude:\n          - { DB_VENDOR: Oracle, QA_CATEGORY: CORE }\n')

    assert scheduleViolations(registry(), workflow) == ["QA job qa-oracle-mssql has a matrix exclusion the registry check cannot read: " +
      "'- { DB_VENDOR: Oracle, QA_CATEGORY: CORE }'. Write it in block style ('- DB_VENDOR: X' then 'QA_CATEGORY: Y' on the next line)."]
  }

  @Test
  void a_matrix_include_sets_no_category_or_database() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        include:\n          - QA_CATEGORY: LDAP\n')

    assert scheduleViolations(registry(), workflow) == ["QA job qa-oracle-mssql sets QA_CATEGORY or DB_VENDOR in a matrix include, which the " +
      "registry check does not read: '- QA_CATEGORY: LDAP'. List the categories and databases in the matrix itself and use 'exclude' to drop combinations."]
  }

  @Test
  void a_matrix_include_of_other_values_is_accepted() {
    CiBuildWorkflow workflow = workflowReplacing(ORACLE_MATRIX, ORACLE_MATRIX + '        include:\n          - BITBUCKET_VERSION: "9.4.21"\n')

    assert scheduleViolations(registry(), workflow) == []
  }

  // Gate

  @Test
  void the_gate_job_exists() {
    CiBuildWorkflow workflow = workflow()
    workflow.jobs.remove('qa-validator')

    assert gateViolations(registry(), workflow) == ['ci-build.yml has no qa-validator job.']
  }

  @Test
  void a_job_the_gate_allows_to_skip_has_a_reason_and_is_needed() {
    CiBuildWorkflow workflow = workflowReplacing("allowed-skips: 'ldap,qa-oracle-mssql'", "allowed-skips: 'ldap,qa-oracle-mssql,publish'")

    assert gateViolations(registry(), workflow) == [
      "qa-validator allows job publish to be skipped but 'allowedSkips' gives no reason for it.",
      'qa-validator allows job publish to be skipped but does not need it.',
    ]
  }

  @Test
  void a_reason_to_skip_is_for_a_job_the_gate_allows_to_skip() {
    QaRegistry registry = registry()
    registry.allowedSkips[POSTGRES_JOB] = 'Never skipped.'

    assert gateViolations(registry, workflow()) ==
      ["'allowedSkips' gives a reason for job qa-postgres, but qa-validator does not allow it to be skipped. Remove the entry."]
  }

  // Modules: the QA tasks of the build

  @Test
  void the_registered_modules_agree_with_the_qa_tasks_of_the_build() {
    QaRegistryCheck check = checkTask(projects())
    List<String> violations = []

    check.checkModules(registry(), violations)

    assert violations == []
  }

  @Test
  void a_project_with_a_qa_task_or_black_box_tests_is_registered() {
    Map<String, QaRegistryCheck.ProjectInfo> projects = projects()
    projects[':it-new'] = new QaRegistryCheck.ProjectInfo(path: ':it-new', qaTasks: [INTEGRATION_TEST])
    projects[':bbt-only'] = new QaRegistryCheck.ProjectInfo(path: ':bbt-only', hasBlackBoxSources: true)

    assert moduleViolations(projects) == [
      ':it-new declares the QA task integrationTest but is not a module of the registry, so CI never runs it. Register it with its categories.',
      ':bbt-only has black-box tests under src/bbt but is not a module of the registry, so CI never runs it. Register it with its categories.',
      ':bbt-only has black-box tests under src/bbt but no BlackBoxTest task runs them.',
    ]
  }

  @Test
  void a_registered_module_is_a_project_with_its_qa_task() {
    Map<String, QaRegistryCheck.ProjectInfo> projects = projects()
    projects.remove(LDAP_MODULE)
    projects[CORE_MODULE].qaTasks = []

    assert moduleViolations(projects) == [
      "Registered module :it-core has no QA task 'integrationTest' (it has: none).",
      'Registered module :it-ldap is not a project of this build.',
    ]
  }

  @Test
  void a_registered_module_has_a_test_source_set_and_a_category() {
    QaRegistry registry = registry()
    registry.modules[CORE_MODULE].sourceSet = 'main'
    registry.categories.remove('LDAP')
    List<String> violations = []

    checkTask(projects()).checkModules(registry, violations)

    assert violations == [
      "Registered module :it-core has source set 'main', expected 'test' or 'bbt'.",
      'Registered module :it-ldap has no category, so CI never runs it.',
    ]
  }

  @Test
  void collects_the_qa_tasks_and_black_box_sources_of_the_projects() {
    Project root = ProjectBuilder.builder().withProjectDir(rootDir).build()
    Project core = child(root, 'it-core')
    core.tasks.register(INTEGRATION_TEST, TestTask)
    core.tasks.register('unitTest', TestTask)
    Project ldap = child(root, 'it-ldap')
    ldap.sourceSets.create('bbt')
    ldap.tasks.register(BLACK_BOX_TEST, BlackBoxTest)
    javaFile(new File(ldap.projectDir, 'src/bbt/java'), 'org/it/ldap/LdapTest.java', 'class LdapTest {}')
    QaRegistryCheck check = root.tasks.register('checkQaRegistry', QaRegistryCheck).get()

    check.collectProjects(root)

    assert check.projects[CORE_MODULE].qaTasks == [INTEGRATION_TEST]
    assert !check.projects[CORE_MODULE].hasBlackBoxSources
    assert check.projects[LDAP_MODULE].qaTasks == [BLACK_BOX_TEST]
    assert check.projects[LDAP_MODULE].blackBoxTasks == [BLACK_BOX_TEST]
    assert check.projects[LDAP_MODULE].hasBlackBoxSources
  }

  // Tests: what the categories select in their module

  @Test
  void every_suite_of_a_module_is_reached_by_a_category() {
    QaRegistryCheck check = checkTask(projects())
    File coreTests = new File(rootDir, 'it-core/src/test/java')
    // Matched by CORE_NIGHTLY but excluded from it, and matched by no category
    javaFile(coreTests, 'org/it/nightly/FlakyNightlySuite.java', 'class FlakyNightlySuite {}')
    javaFile(coreTests, 'org/it/other/OrphanSuite.java', 'class OrphanSuite {}')
    List<String> violations = []

    check.checkTests(registry(), violations)

    assert violations == [
      'Test suite org.it.nightly.FlakyNightlySuite of :it-core is reached by no category, so CI never runs it.',
      'Test suite org.it.other.OrphanSuite of :it-core is reached by no category, so CI never runs it.',
    ]
  }

  @Test
  void a_suite_listed_by_a_reached_suite_is_reached() {
    assert QaRegistryCheck.nestedSimpleNames('@Suite.SuiteClasses({ CoreChildSuite.class, Other.class })') == ['CoreChildSuite', 'Other']
    assert QaRegistryCheck.nestedSimpleNames('@SelectClasses(value = CoreChildSuite.class)') == ['CoreChildSuite']
    Map<String, String> sources = [
      (A_SUITE)         : '@Suite.SuiteClasses({BSuite.class})',
      'org.b.BSuite'    : '@SelectClasses({CTest.class})',
      'org.c.CTest'     : '',
      'org.d.OtherSuite': '',
    ]

    assert QaRegistryCheck.withNestedClasses([A_SUITE] as Set, sources) == [A_SUITE, 'org.b.BSuite', 'org.c.CTest'] as Set
  }

  @Test
  void a_category_pattern_or_tag_selects_a_test_of_its_module() {
    QaRegistry registry = registry()
    registry.categories['CORE'].tests = [CORE_SUITES, 'org.it.gone.*Suite']
    registry.categories['CORE_NIGHTLY'].excludeTests = ['org.it.nightly.Gone*']
    registry.categories['LDAP'].tags = ['ldap', 'saml']
    List<String> violations = []

    checkTask(projects()).checkTests(registry, violations)

    assert violations == [
      "Category CORE: test pattern 'org.it.gone.*Suite' matches no test class of :it-core.",
      "Category CORE_NIGHTLY: exclude pattern 'org.it.nightly.Gone*' matches no test class of :it-core.",
      "Category LDAP: JUnit tag 'saml' appears in no test class of :it-ldap.",
    ]
  }

  @Test
  void matches_test_classes_like_a_gradle_test_filter() {
    assert QaRegistryCheck.matches(CORE_SUITES, CORE_SUITE)
    assert QaRegistryCheck.matches('org.it.*', CORE_SUITE)
    assert !QaRegistryCheck.matches(CORE_SUITES, 'org.it.core.CoreTest')
    // Without a package, the pattern matches the simple name
    assert QaRegistryCheck.matches('*Suite', CORE_SUITE)
    assert QaRegistryCheck.matches('CoreSuite', CORE_SUITE)
    // A lower-case last segment selects a method of the class
    assert QaRegistryCheck.matches('org.it.core.CoreSuite.runsAll', CORE_SUITE)
    assert !QaRegistryCheck.matches('org.it.core.CoreSuite.runs*', CORE_SUITE)
  }

  // Extracted modules

  @Test
  void an_extracted_module_artifact_is_declared_or_used_in_a_build_script() {
    assert extractedModuleViolations("dependency 'org.sonarsource.core:sonar-core-api:1.0'") == []
    assert extractedModuleViolations("entry 'sonar-core-api'") == []
    assert extractedModuleViolations("dependency 'org.sonarsource.core:sonar-core-api-impl:1.0'") ==
      ['Extracted module core: artifact sonar-core-api is declared or used in no build script of this build.']
  }

  @Test
  void an_extracted_module_is_described_and_lists_registered_categories() {
    QaRegistry registry = registry()
    registry.extractedModules[0].qa = ''
    registry.extractedModules[0].categoriesHere = ['CORE', 'GONE']

    assert extractedModuleViolations("'sonar-core-api'", registry) == [
      "Extracted module 'core' needs a name, repository, artifacts and the place where its QA runs ('qa').",
      'Extracted module core lists category GONE, which is not registered.',
    ]
  }

  // Generated files

  @Test
  void the_generated_files_are_up_to_date() {
    QaRegistryCheck check = checkTask([:])
    writeGeneratedFiles()
    List<String> upToDate = []
    check.checkGeneratedFiles(registry(), upToDate)

    new File(rootDir, '.github/ci-files/jobs-general.txt').text = 'CORE\nLDAP\n'
    new File(rootDir, '.github/ci-files/qa-category-tasks.sh').delete()
    List<String> outOfDate = []
    check.checkGeneratedFiles(registry(), outOfDate)

    assert upToDate == []
    assert outOfDate == [
      '.github/ci-files/jobs-general.txt is out of date with the registry. Run `./gradlew :private:generateQaFiles`.',
      '.github/ci-files/qa-category-tasks.sh is out of date with the registry. Run `./gradlew :private:generateQaFiles`.',
    ]
  }

  // The whole check

  @Test
  void passes_when_the_registry_the_build_and_ci_agree() {
    QaRegistryCheck check = wholeCheck(ciBuildYaml())

    check.check()
  }

  @Test
  void fails_with_every_violation() {
    QaRegistryCheck check = wholeCheck(QaFixtures.replacing(ciBuildYaml(), "allowed-skips: 'ldap,qa-oracle-mssql'", "allowed-skips: 'ldap'"))

    GradleException e = assertThrows(GradleException) { check.check() }

    assert e.message == 'QA registry check failed (.github/ci-files/qa-registry.json):\n' +
      "  - 'allowedSkips' gives a reason for job qa-oracle-mssql, but qa-validator does not allow it to be skipped. Remove the entry."
  }

  // Helpers

  private static List<String> categoryViolations(Closure<?> change) {
    QaRegistry registry = registry()
    change(registry.categories['CORE'])
    List<String> violations = []
    QaRegistryCheck.checkCategories(registry, violations)
    violations
  }

  private static List<String> scheduleViolations(QaRegistry registry, CiBuildWorkflow workflow) {
    List<String> violations = []
    QaRegistryCheck.checkSchedule(registry, workflow, violations)
    violations
  }

  private static List<String> gateViolations(QaRegistry registry, CiBuildWorkflow workflow) {
    List<String> violations = []
    QaRegistryCheck.checkGate(registry, workflow, violations)
    violations
  }

  private List<String> moduleViolations(Map<String, QaRegistryCheck.ProjectInfo> projects) {
    List<String> violations = []
    checkTask(projects).checkModules(registry(), violations)
    violations
  }

  private List<String> extractedModuleViolations(String buildScript, QaRegistry registry = registry()) {
    File script = new File(rootDir, 'build.gradle')
    script.text = buildScript
    QaRegistryCheck check = checkTask([:])
    check.buildScripts = [script]
    List<String> violations = []
    check.checkExtractedModules(registry, violations)
    violations
  }

  /**
   * The projects of the fixture registry, with test sources every category reaches: the CORE suites (one listing a
   * child suite), the nightly suite, a flaky test that CORE_NIGHTLY excludes and the LDAP black-box test tagged 'ldap'.
   */
  private Map<String, QaRegistryCheck.ProjectInfo> projects() {
    File coreTests = new File(rootDir, 'it-core/src/test/java')
    javaFile(coreTests, 'org/it/core/CoreSuite.java', '@Suite.SuiteClasses({CoreChildSuite.class}) class CoreSuite {}')
    javaFile(coreTests, 'org/it/core/CoreChildSuite.java', 'class CoreChildSuite {}')
    javaFile(coreTests, 'org/it/nightly/NightlySuite.java', 'class NightlySuite {}')
    javaFile(coreTests, 'org/it/nightly/FlakyNightlyTest.java', 'class FlakyNightlyTest {}')
    File ldapTests = new File(rootDir, 'it-ldap/src/bbt/java')
    javaFile(ldapTests, 'org/it/ldap/LdapTest.java', '@Tag("ldap") class LdapTest {}')
    [
      (CORE_MODULE): new QaRegistryCheck.ProjectInfo(path: CORE_MODULE, qaTasks: [INTEGRATION_TEST], javaDirs: [test: [coreTests] as Set]),
      (LDAP_MODULE): new QaRegistryCheck.ProjectInfo(path: LDAP_MODULE, qaTasks: [BLACK_BOX_TEST], blackBoxTasks: [BLACK_BOX_TEST],
        hasBlackBoxSources: true, javaDirs: [bbt: [ldapTests] as Set]),
    ]
  }

  private QaRegistryCheck checkTask(Map<String, QaRegistryCheck.ProjectInfo> projects) {
    Project root = ProjectBuilder.builder().withProjectDir(rootDir).build()
    QaRegistryCheck check = root.tasks.register('checkQaRegistry', QaRegistryCheck).get()
    check.rootDir = rootDir
    check.projects = projects
    check
  }

  /** The task as private/build.gradle configures it, on the fixtures with the generated files and the test sources. */
  private QaRegistryCheck wholeCheck(String ciBuild) {
    QaRegistryCheck check = checkTask(projects())
    check.registryFile = file(QaRegistry.PATH, registryJson())
    check.ciBuildWorkflow = file('.github/workflows/ci-build.yml', ciBuild)
    check.buildScripts = [file('build.gradle', "dependency 'org.sonarsource.core:sonar-core-api:1.0'")]
    writeGeneratedFiles()
    check
  }

  private void writeGeneratedFiles() {
    registry().generatedFiles().each { String path, String content -> file(path, content) }
  }

  private File file(String path, String content) {
    File f = new File(rootDir, path)
    f.parentFile.mkdirs()
    f.text = content
    f
  }

  private static Project child(Project root, String name) {
    Project project = ProjectBuilder.builder().withName(name).withParent(root).build()
    project.version = '1.0-SNAPSHOT'
    project.pluginManager.apply('java')
    project
  }

  private static void javaFile(File dir, String path, String content) {
    File f = new File(dir, path)
    f.parentFile.mkdirs()
    f.text = content
  }
}
