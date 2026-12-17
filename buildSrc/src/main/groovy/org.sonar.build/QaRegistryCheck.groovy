package org.sonar.build

import java.util.regex.Pattern
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test

/**
 * Fails when the QA registry ({@value QaRegistry#PATH}), the build and .github/workflows/ci-build.yml disagree:
 * <ul>
 *   <li>a module declares a QA task or black-box tests that are not registered;</li>
 *   <li>a registered category matches no test, or a test suite of a registered module is reached by no category;</li>
 *   <li>a category is run by no CI job, or its jobs, schedules or databases differ from what ci-build.yml runs;</li>
 *   <li>the qa-validator gate allows a skip the registry gives no reason for (check-qa-validator-needs.sh checks that
 *   the gate needs every job);</li>
 *   <li>a file generated from the registry is out of date.</li>
 * </ul>
 */
abstract class QaRegistryCheck extends DefaultTask {
  static final List<String> QA_TASK_NAMES = ['integrationTest', 'blackBoxTest']
  protected static final String UTF_8 = 'UTF-8'
  protected static final Pattern SUITE = ~/Suite(Child)?$/
  protected static final Pattern NESTED_CLASSES = ~/@(?:Suite\.)?(?:SuiteClasses|SelectClasses)\s*\(\s*(?:value\s*=\s*)?\{?([^)}]*)/
  protected static final Pattern CLASS_LITERAL = ~/(\w+)\.class/

  @InputFile
  File registryFile
  @InputFile
  File ciBuildWorkflow
  /** The build scripts of the build, where the extracted modules' artifacts are declared or used. */
  @InputFiles
  List<File> buildScripts = []
  @Internal
  File rootDir
  @Internal
  Map<String, ProjectInfo> projects = [:]

  static class ProjectInfo {
    String path
    List<String> qaTasks = []
    List<String> blackBoxTasks = []
    boolean hasBlackBoxSources
    Map<String, Set<File>> javaDirs = [:]
  }

  QaRegistryCheck() {
    group = 'verification'
    description = 'Checks that every QA task is registered in the QA registry and that CI runs what the registry says.'
    outputs.upToDateWhen { false }
  }

  /** Must run once all projects are evaluated, so that their QA tasks and source sets are visible. */
  void collectProjects(Project root) {
    rootDir = root.rootDir
    projects = root.allprojects.collectEntries { Project p ->
      ProjectInfo info = new ProjectInfo(path: p.path)
      Set<String> testTasks = p.tasks.withType(Test).names
      info.blackBoxTasks = p.tasks.withType(BlackBoxTest).names as List
      info.qaTasks = testTasks.findAll { QA_TASK_NAMES.contains(it) || info.blackBoxTasks.contains(it) } as List
      SourceSetContainer sourceSets = p.extensions.findByType(SourceSetContainer)
      if (sourceSets != null) {
        info.javaDirs = javaDirsOf(sourceSets)
        info.hasBlackBoxSources = !javaFiles(info.javaDirs['bbt'] ?: [] as Set).isEmpty()
      }
      [(p.path): info]
    }
  }

  protected static Map<String, Set<File>> javaDirsOf(SourceSetContainer sourceSets) {
    ['test', 'bbt'].findAll { sourceSets.findByName(it) != null }.collectEntries { String name ->
      [(name): sourceSets.getByName(name).java.srcDirs]
    }
  }

  @TaskAction
  void check() {
    QaRegistry registry = QaRegistry.parse(registryFile.getText(UTF_8))
    CiBuildWorkflow workflow = CiBuildWorkflow.parse(ciBuildWorkflow.getText(UTF_8))
    List<String> violations = []
    checkModules(registry, violations)
    checkCategories(registry, violations)
    checkTests(registry, violations)
    checkSchedule(registry, workflow, violations)
    checkGate(registry, workflow, violations)
    checkExtractedModules(registry, violations)
    checkGeneratedFiles(registry, violations)
    if (!violations.isEmpty()) {
      throw new GradleException("QA registry check failed (${QaRegistry.PATH}):\n  - " + violations.join('\n  - '))
    }
  }

  protected void checkModules(QaRegistry registry, List<String> violations) {
    projects.values().each { ProjectInfo p ->
      if ((!p.qaTasks.isEmpty() || p.hasBlackBoxSources) && !registry.modules.containsKey(p.path)) {
        String what = p.qaTasks.isEmpty() ? 'has black-box tests under src/bbt' : "declares the QA task ${p.qaTasks.join(', ')}"
        violations << "${p.path} $what but is not a module of the registry, so CI never runs it. Register it with its categories."
      }
      if (p.hasBlackBoxSources && p.blackBoxTasks.isEmpty()) {
        violations << "${p.path} has black-box tests under src/bbt but no BlackBoxTest task runs them."
      }
    }
    registry.modules.values().each { QaRegistry.Module m ->
      ProjectInfo p = projects[m.path]
      if (p == null) {
        violations << "Registered module ${m.path} is not a project of this build."
      } else if (!p.qaTasks.contains(m.testTask)) {
        violations << "Registered module ${m.path} has no QA task '${m.testTask}' (it has: ${p.qaTasks ?: 'none'})."
      }
      if (!['test', 'bbt'].contains(m.sourceSet)) {
        violations << "Registered module ${m.path} has source set '${m.sourceSet}', expected 'test' or 'bbt'."
      }
      if (registry.categoriesOf(m.path).isEmpty()) {
        violations << "Registered module ${m.path} has no category, so CI never runs it."
      }
    }
  }

  protected static void checkCategories(QaRegistry registry, List<String> violations) {
    registry.categories.values().each { QaRegistry.Category c ->
      String name = "Category ${c.name}"
      if (!registry.modules.containsKey(c.module)) {
        violations << "$name runs module '${c.module}', which is not a module of the registry."
      }
      if (!c.owner?.trim()) {
        violations << "$name has no owner."
      }
      if (c.tests.isEmpty() && c.tags.isEmpty()) {
        violations << "$name selects no tests: give it 'tests' patterns or JUnit 'tags'."
      }
      if (c.editions == null) {
        violations << "$name has no 'editions' (use [] when it starts no Orchestrator)."
      } else if (!QaRegistry.EDITIONS.containsAll(c.editions)) {
        violations << "$name has unknown editions ${c.editions - QaRegistry.EDITIONS}, expected some of ${QaRegistry.EDITIONS}."
      }
      if (!QaRegistry.SCHEDULES.containsAll(c.schedules)) {
        violations << "$name has unknown schedules ${c.schedules - QaRegistry.SCHEDULES}, expected some of ${QaRegistry.SCHEDULES}."
      }
      if (!QaRegistry.DATABASES.containsAll(c.databases)) {
        violations << "$name has unknown databases ${c.databases - QaRegistry.DATABASES}, expected some of ${QaRegistry.DATABASES}."
      }
      if (!c.schedules.containsAll(QaRegistry.EVERY_SCHEDULE) && !c.reason?.trim()) {
        violations << "$name does not run on every schedule ${QaRegistry.EVERY_SCHEDULE} but gives no 'reason'."
      }
    }
  }

  protected void checkTests(QaRegistry registry, List<String> violations) {
    registry.modules.values().each { QaRegistry.Module m ->
      ProjectInfo p = projects[m.path]
      if (p == null) {
        return
      }
      Map<String, String> sources = sourcesOf(p.javaDirs[m.sourceSet] ?: [] as Set)
      Set<String> reached = []
      registry.categoriesOf(m.path).each { QaRegistry.Category c ->
        checkSelection(c, m.path, sources, violations)
        reached.addAll(reachedBy(c, sources))
      }
      reached = withNestedClasses(reached, sources)
      sources.keySet().findAll { SUITE.matcher(it).find() && !reached.contains(it) }.sort().each {
        violations << "Test suite $it of ${m.path} is reached by no category, so CI never runs it."
      }
    }
  }

  /** Class name to source text, for every Java file under the directories. */
  protected static Map<String, String> sourcesOf(Set<File> dirs) {
    javaFiles(dirs).collectEntries { File f, File dir ->
      String relative = dir.toPath().relativize(f.toPath()).toString().replace('\\', '/')
      [(relative.replaceAll(/\.java$/, '').replace('/', '.')): f.getText(UTF_8)]
    }
  }

  /** Reports the test patterns and tags of the category that select nothing in its module. */
  protected static void checkSelection(QaRegistry.Category c, String module, Map<String, String> sources, List<String> violations) {
    c.tests.findAll { pattern -> !sources.keySet().any { matches(pattern, it) } }.each {
      violations << "Category ${c.name}: test pattern '$it' matches no test class of $module."
    }
    c.excludeTests.findAll { pattern -> !sources.keySet().any { matches(pattern, it) } }.each {
      violations << "Category ${c.name}: exclude pattern '$it' matches no test class of $module."
    }
    c.tags.findAll { tag -> !sources.values().any { it.contains("\"$tag\"") } }.each {
      violations << "Category ${c.name}: JUnit tag '$it' appears in no test class of $module."
    }
  }

  /** The classes the category selects by name; every class of the module when it selects JUnit tags. */
  protected static Set<String> reachedBy(QaRegistry.Category c, Map<String, String> sources) {
    if (!c.tags.isEmpty()) {
      return sources.keySet()
    }
    sources.keySet().findAll { cls -> c.tests.any { matches(it, cls) } && !c.excludeTests.any { matches(it, cls) } } as Set
  }

  protected static void checkSchedule(QaRegistry registry, CiBuildWorkflow workflow, List<String> violations) {
    List<CiBuildWorkflow.Job> qaJobs = workflow.jobs.values().findAll { it.isQa() }
    Set<String> matrixJobs = qaJobs.findAll { it.isQaJobsMatrix() }*.id as Set
    if (matrixJobs != (registry.matrixJobs as Set)) {
      violations << "'matrixJobs' is ${registry.matrixJobs.sort()} but the jobs of ci-build.yml running the QA_JOBS matrix are ${matrixJobs.sort()}."
    }
    Map<String, Set<String>> jobs = [:].withDefault { [] as Set }
    Map<String, Set<String>> schedules = [:].withDefault { [] as Set }
    Map<String, Set<String>> databases = [:].withDefault { [] as Set }
    qaJobs.each { CiBuildWorkflow.Job job ->
      List<String> jobSchedules = CiBuildWorkflow.schedules(job.condition)
      if (jobSchedules == null) {
        violations << "QA job ${job.id} has the condition '${job.condition}', which the registry check does not know how to schedule."
        return
      }
      if (job.databases.isEmpty()) {
        violations << "QA job ${job.id} passes no DB_VENDOR to ${job.workflow()}, so its database is unknown."
      }
      job.excludes.findAll { it.QA_CATEGORY && !registry.categories.containsKey(it.QA_CATEGORY) }.each {
        violations << "QA job ${job.id} excludes category ${it.QA_CATEGORY}, which is not registered. Remove the exclusion."
      }
      job.unreadableExcludes.each {
        violations << "QA job ${job.id} has a matrix exclusion the registry check cannot read: '$it'. Write it in block style " +
          "('- DB_VENDOR: X' then 'QA_CATEGORY: Y' on the next line)."
      }
      // GitHub Actions drops only the combinations matching every key, so another key makes the exclusion partial
      job.excludes.findAll { !(it.keySet() - ['QA_CATEGORY', 'DB_VENDOR']).isEmpty() }.each {
        violations << "QA job ${job.id} has a matrix exclusion on other keys than QA_CATEGORY and DB_VENDOR, which the registry " +
          "check cannot follow: $it. Exclude on QA_CATEGORY and DB_VENDOR only."
      }
      job.unreadableIncludes.each {
        violations << "QA job ${job.id} sets QA_CATEGORY or DB_VENDOR in a matrix include, which the registry check does not " +
          "read: '$it'. List the categories and databases in the matrix itself and use 'exclude' to drop combinations."
      }
      List<String> categories = job.isQaJobsMatrix() ? registry.categories.values().findAll { registry.inMatrix(it) }*.name : job.categories
      if (categories.isEmpty() && !job.isQaJobsMatrix()) {
        violations << "QA job ${job.id} passes no QA_CATEGORY to ${job.workflow()}."
      }
      categories.findAll { !registry.categories.containsKey(it) }.each {
        violations << "QA job ${job.id} runs category $it, which is not registered."
      }
      categories.findAll { registry.categories.containsKey(it) }.each { String name ->
        List<String> runs = schedulesFor(job, registry.categories[name], jobSchedules)
        List<String> dbs = databasesFor(job, name)
        if (!runs.isEmpty() && !dbs.isEmpty()) {
          jobs[name] << job.id
          schedules[name].addAll(runs)
          databases[name].addAll(dbs)
        }
      }
    }
    registry.categories.values().each { QaRegistry.Category c ->
      if (jobs[c.name].isEmpty()) {
        violations << "Category ${c.name} is run by no job of ci-build.yml: add it to the general QA matrix (${registry.matrixJobs.join(', ')}) or to a dedicated job."
        return
      }
      compare(violations, c.name, 'jobs', c.jobs, jobs[c.name])
      compare(violations, c.name, 'schedules', c.schedules, schedules[c.name])
      compare(violations, c.name, 'databases', c.databases, databases[c.name])
    }
  }

  /**
   * The schedules on which the job runs the category. The QA_JOBS matrix runs it on PRs and full QA when it is in
   * jobs-general.txt, and nightly when it is in jobs-nightly.txt.
   */
  protected static List<String> schedulesFor(CiBuildWorkflow.Job job, QaRegistry.Category c, List<String> jobSchedules) {
    if (!job.isQaJobsMatrix()) {
      return jobSchedules
    }
    List<String> listed = (c.schedules.contains(QaRegistry.PR) ? [QaRegistry.PR, QaRegistry.FULL_QA] : []) +
      (c.schedules.contains(QaRegistry.NIGHTLY) ? [QaRegistry.NIGHTLY] : [])
    jobSchedules.intersect(listed)
  }

  /** The databases on which the job runs the category, without its matrix exclusions. */
  protected static List<String> databasesFor(CiBuildWorkflow.Job job, String category) {
    job.databases.findAll { db -> !job.excludes.any { excludes(it, category, db) } }
  }

  /**
   * Whether a matrix exclusion drops the category on the database. As in GitHub Actions, an exclusion that names only
   * DB_VENDOR drops that database for every category, and one that names only QA_CATEGORY drops it on every database.
   */
  protected static boolean excludes(Map<String, String> exclude, String category, String db) {
    (exclude.QA_CATEGORY || exclude.DB_VENDOR) &&
      (!exclude.QA_CATEGORY || exclude.QA_CATEGORY == category) &&
      (!exclude.DB_VENDOR || exclude.DB_VENDOR.toLowerCase() == db)
  }

  protected static void compare(List<String> violations, String category, String field, List<String> declared, Set<String> actual) {
    if ((declared as Set) != actual) {
      violations << "Category $category declares $field ${declared.sort()} but ci-build.yml runs it with ${actual.sort()}."
    }
  }

  protected static void checkGate(QaRegistry registry, CiBuildWorkflow workflow, List<String> violations) {
    CiBuildWorkflow.Job gate = workflow.jobs[CiBuildWorkflow.GATE_JOB]
    if (gate == null) {
      violations << "ci-build.yml has no ${CiBuildWorkflow.GATE_JOB} job."
      return
    }
    workflow.allowedSkips.findAll { !registry.allowedSkips[it]?.trim() }.each {
      violations << "${gate.id} allows job $it to be skipped but 'allowedSkips' gives no reason for it."
    }
    registry.allowedSkips.keySet().findAll { !workflow.allowedSkips.contains(it) }.each {
      violations << "'allowedSkips' gives a reason for job $it, but ${gate.id} does not allow it to be skipped. Remove the entry."
    }
    workflow.allowedSkips.findAll { !gate.needs.contains(it) }.each {
      violations << "${gate.id} allows job $it to be skipped but does not need it."
    }
  }

  protected void checkExtractedModules(QaRegistry registry, List<String> violations) {
    String scripts = buildScripts.collect { it.getText(UTF_8) }.join('\n')
    registry.extractedModules.each { QaRegistry.ExtractedModule e ->
      if (!e.name?.trim() || !e.repository?.trim() || !e.qa?.trim() || e.artifacts.isEmpty()) {
        violations << "Extracted module '${e.name}' needs a name, repository, artifacts and the place where its QA runs ('qa')."
      }
      // As 'name' in a dependency set, or as group:name, group:name:version or group:name in a dependency
      e.artifacts.findAll { a -> !Pattern.compile("[:'\"]${Pattern.quote(a)}[:'\"]").matcher(scripts).find() }.each {
        violations << "Extracted module ${e.name}: artifact $it is declared or used in no build script of this build."
      }
      e.categoriesHere.findAll { !registry.categories.containsKey(it) }.each {
        violations << "Extracted module ${e.name} lists category $it, which is not registered."
      }
    }
  }

  protected void checkGeneratedFiles(QaRegistry registry, List<String> violations) {
    registry.generatedFiles().each { String path, String content ->
      File file = new File(rootDir, path)
      if (!file.isFile() || file.getText(UTF_8) != content) {
        violations << "$path is out of date with the registry. Run `${QaRegistry.GENERATE_COMMAND}`."
      }
    }
  }

  /** Adds the classes the reached suites run through @Suite.SuiteClasses or @SelectClasses, transitively. */
  protected static Set<String> withNestedClasses(Set<String> reached, Map<String, String> sources) {
    Map<String, List<String>> bySimpleName = sources.keySet().groupBy { it.substring(it.lastIndexOf('.') + 1) }
    Set<String> all = new HashSet<>(reached)
    List<String> queue = new ArrayList<>(reached)
    while (!queue.isEmpty()) {
      String cls = queue.remove(queue.size() - 1)
      nestedSimpleNames(sources[cls] ?: '').collectMany { bySimpleName[it] ?: [] }.findAll { all.add(it) }.each { queue << it }
    }
    all
  }

  /** Simple names of the classes listed in the @Suite.SuiteClasses or @SelectClasses annotations of a source. */
  protected static List<String> nestedSimpleNames(String source) {
    NESTED_CLASSES.matcher(source).findAll().collectMany { List<String> annotation ->
      CLASS_LITERAL.matcher(annotation[1]).findAll().collect { List<String> literal -> literal[1] }
    }
  }

  /**
   * Whether a Gradle test filter pattern (includeTestsMatching) selects a class: '*' matches any characters, a pattern
   * without a package matches the simple class name, and a trailing lower-case segment selects a method of the class.
   */
  static boolean matches(String pattern, String className) {
    if (toRegex(pattern).matcher(className).matches()) {
      return true
    }
    if (!pattern.contains('.')) {
      return toRegex(pattern).matcher(className.substring(className.lastIndexOf('.') + 1)).matches()
    }
    String last = pattern.substring(pattern.lastIndexOf('.') + 1)
    !last.isEmpty() && Character.isLowerCase(last.charAt(0)) && !last.contains('*') &&
      toRegex(pattern.substring(0, pattern.lastIndexOf('.'))).matcher(className).matches()
  }

  protected static Pattern toRegex(String pattern) {
    Pattern.compile(pattern.split(/\*/, -1).collect { Pattern.quote(it) }.join('.*'))
  }

  /** Java files under the directories, each paired with the directory it was found in. */
  protected static Map<File, File> javaFiles(Set<File> dirs) {
    Map<File, File> files = [:]
    dirs.findAll { it.isDirectory() }.each { File dir ->
      dir.traverse(type: groovy.io.FileType.FILES, nameFilter: ~/.*\.java$/) { File f -> files[f] = dir }
    }
    files
  }
}
