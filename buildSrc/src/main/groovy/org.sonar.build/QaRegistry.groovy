package org.sonar.build

import groovy.json.JsonSlurper
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test

/**
 * The QA registry, {@value #PATH}: every QA category with the module and tests it runs, the editions it installs,
 * the databases and schedules it runs on, the CI jobs that run it and the squad that owns it.
 *
 * <ul>
 *   <li>The QA tasks of the registered modules select their tests with {@link #selectTests} and {@link #junitTags}.</li>
 *   <li>{@code ./gradlew :private:generateQaFiles} writes the CI files derived from it ({@link #generatedFiles}).</li>
 *   <li>{@code ./gradlew :private:checkQaRegistry} (part of {@code check}) fails when the registry, the build and
 *   {@code ci-build.yml} disagree.</li>
 * </ul>
 */
class QaRegistry {
  static final String PATH = '.github/ci-files/qa-registry.json'
  static final String GENERATE_COMMAND = './gradlew :private:generateQaFiles'

  static final String PR = 'pr'
  static final String PR_PATHS = 'pr-paths'
  static final String FULL_QA = 'full-qa'
  static final String NIGHTLY = 'nightly'
  static final List<String> SCHEDULES = [PR, PR_PATHS, FULL_QA, NIGHTLY]
  static final List<String> EVERY_SCHEDULE = [PR, FULL_QA, NIGHTLY]
  static final List<String> EDITIONS = ['ce', 'de', 'ee', 'lw', 'dc']
  static final List<String> DATABASES = ['postgres', 'oracle', 'mssql', 'h2']

  private static final Map<String, QaRegistry> CACHE = [:]
  private static final Object CACHE_LOCK = new Object()

  static class Module {
    String path
    String testTask
    String sourceSet
    List<String> extraBuildTasks = []

    String buildTask() {
      "$path:${sourceSet == 'test' ? 'testClasses' : sourceSet + 'Classes'}"
    }
  }

  static class Category {
    String name
    String module
    List<String> tests = []
    List<String> excludeTests = []
    List<String> tags = []
    List<String> editions
    List<String> databases = []
    List<String> schedules = []
    List<String> jobs = []
    String owner
    String reason
  }

  static class ExtractedModule {
    String name
    String repository
    List<String> artifacts = []
    String qa
    boolean testedAgainstServer
    List<String> categoriesHere = []
  }

  Map<String, Module> modules = [:]
  Map<String, Category> categories = [:]
  List<String> matrixJobs = []
  Map<String, String> allowedSkips = [:]
  List<ExtractedModule> extractedModules = []

  static QaRegistry of(Project project) {
    load(project.rootProject.file(PATH))
  }

  static QaRegistry load(File file) {
    String key = "${file.canonicalPath}@${file.lastModified()}"
    synchronized (CACHE_LOCK) {
      QaRegistry registry = CACHE[key]
      if (registry == null) {
        registry = parse(file.getText('UTF-8'))
        CACHE.clear()
        CACHE[key] = registry
      }
      return registry
    }
  }

  static QaRegistry parse(String json) {
    Map root = (Map) new JsonSlurper().parseText(json)
    QaRegistry registry = new QaRegistry()
    (root.modules as Map ?: [:]).each { String path, Map m ->
      registry.modules[path] = new Module(path: path, testTask: m.testTask, sourceSet: m.sourceSet,
        extraBuildTasks: strings(m.extraBuildTasks))
    }
    (root.categories as Map ?: [:]).each { String name, Map c ->
      registry.categories[name] = new Category(name: name, module: c.module, tests: strings(c.tests),
        excludeTests: strings(c.excludeTests), tags: strings(c.tags),
        editions: c.containsKey('editions') ? strings(c.editions) : null, databases: strings(c.databases),
        schedules: strings(c.schedules), jobs: strings(c.jobs), owner: c.owner, reason: c.reason)
    }
    registry.matrixJobs = strings(root.matrixJobs)
    (root.allowedSkips as Map ?: [:]).each { String job, Object reason -> registry.allowedSkips[job] = reason as String }
    (root.extractedModules as List ?: []).each { Map e ->
      registry.extractedModules << new ExtractedModule(name: e.name, repository: e.repository,
        artifacts: strings(e.artifacts), qa: e.qa, testedAgainstServer: Boolean.TRUE == e.testedAgainstServer,
        categoriesHere: strings(e.categoriesHere))
    }
    registry
  }

  private static List<String> strings(Object value) {
    value == null ? [] : (value as List).collect { it as String }
  }

  List<Category> categoriesOf(String modulePath) {
    categories.values().findAll { it.module == modulePath }
  }

  /**
   * The category a QA task of the project runs: the -Dcategory one when it belongs to the project. Null otherwise, even
   * for a project with a single category: all its tests run, so a local --tests filter still finds its test.
   */
  Category categoryFor(String projectPath, String requested) {
    categoriesOf(projectPath).find { it.name == requested }
  }

  /** Restricts a QA task to the tests of its category. */
  static void selectTests(Test task) {
    Category category = of(task.project).categoryFor(task.project.path, System.getProperty('category'))
    if (category == null) {
      return
    }
    task.filter {
      category.tests.each { pattern -> it.includeTestsMatching(pattern) }
      category.excludeTests.each { pattern -> it.excludeTestsMatching(pattern) }
    }
  }

  /** The JUnit tags a QA task of the project includes for its category, empty when it selects tests by name. */
  static List<String> junitTags(Project project) {
    Category category = of(project).categoryFor(project.path, System.getProperty('category'))
    category == null ? [] : category.tags
  }

  boolean inMatrix(Category category) {
    category.jobs.any { matrixJobs.contains(it) }
  }

  /** Categories the general QA matrix runs for one schedule, in registry order. */
  List<String> matrixCategories(String schedule) {
    categories.values().findAll { inMatrix(it) && it.schedules.contains(schedule) }*.name
  }

  /** Path relative to the repository root to content, for every file generated from the registry. */
  Map<String, String> generatedFiles() {
    [
      '.github/ci-files/jobs-general.txt'       : lines(matrixCategories(PR)),
      '.github/ci-files/jobs-nightly.txt'       : lines(matrixCategories(NIGHTLY)),
      '.github/ci-files/qa-category-tasks.sh'   : categoryTasksScript(),
      '.github/ci-files/resolve-qa-editions.sh' : editionsScript(),
    ]
  }

  private static String lines(List<String> values) {
    values.collect { it + '\n' }.join('')
  }

  private String categoryTasksScript() {
    StringBuilder sb = new StringBuilder()
    sb << '#!/bin/bash\n'
    sb << generatedHeader()
    sb << '#\n'
    sb << '# Sets BUILD_TASK and TEST_TASK, the Gradle tasks that compile and run the tests of QA_CATEGORY.\n'
    sb << '# Sourced by run-qa.sh.\n'
    sb << '# shellcheck disable=SC2034 # BUILD_TASK and TEST_TASK are read by run-qa.sh\n\n'
    sb << 'case "${QA_CATEGORY:-}" in\n'
    modules.values().each { Module module ->
      List<String> names = categoriesOf(module.path)*.name
      if (!names.isEmpty()) {
        sb << casePattern(names)
        sb << "    BUILD_TASK=\"${(module.extraBuildTasks + module.buildTask()).join(' ')}\"\n"
        sb << "    TEST_TASK=\"${module.path}:${module.testTask}\" ;;\n"
      }
    }
    sb << '  *)\n'
    sb << "    echo \"::error::QA_CATEGORY='\${QA_CATEGORY:-}' is not registered in ${PATH}\" >&2\n"
    sb << '    exit 1 ;;\n'
    sb << 'esac\n'
    sb.toString()
  }

  private String editionsScript() {
    Map<String, List<String>> byEditions = [:]
    categories.values().each { Category c ->
      String tags = (c.editions == null ? EDITIONS : c.editions).collect { "artifact-$it" }.join(' ')
      byEditions.computeIfAbsent(tags) { [] } << c.name
    }
    StringBuilder sb = new StringBuilder()
    sb << '#!/bin/bash\n'
    sb << generatedHeader()
    sb << '#\n'
    sb << '# Maps a QA_CATEGORY to the "artifact-<edition>" cache tag(s) it needs, so QA jobs only restore the SonarQube\n'
    sb << '# distribution zip(s) their test suites install an Orchestrator against, instead of all 5 editions every time.\n'
    sb << '# See .github/composite/cache/action.yml for what each tag gates. A category with no editions starts no\n'
    sb << '# Orchestrator. Unregistered categories fall back to restoring every edition.\n\n'
    sb << 'case "${QA_CATEGORY:-}" in\n'
    byEditions.each { String tags, List<String> names ->
      sb << casePattern(names)
      sb << "    echo \"$tags\" ;;\n"
    }
    sb << '  *)\n'
    sb << "    echo \"::warning::QA_CATEGORY='\${QA_CATEGORY:-}' is not registered in ${PATH}, restoring all editions\" >&2\n"
    sb << "    echo \"${EDITIONS.collect { "artifact-$it" }.join(' ')}\" ;;\n"
    sb << 'esac\n'
    sb.toString()
  }

  private static String generatedHeader() {
    "# Generated from ${PATH} by `${GENERATE_COMMAND}`. Do not edit: change the registry and regenerate.\n"
  }

  private static String casePattern(List<String> names) {
    List<String> rows = []
    String row = ''
    names.each { String name ->
      String next = row ? "$row|$name" : name
      if (row && next.length() > 100) {
        rows << row
        row = name
      } else {
        row = next
      }
    }
    rows << row
    '  ' + rows.join('| \\\n  ') + ')\n'
  }
}
