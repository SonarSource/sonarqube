package org.sonar.build

import java.util.regex.Matcher

/**
 * The parts of .github/workflows/ci-build.yml the QA registry is checked against: the jobs, the QA categories and
 * databases each one passes to its reusable workflow, its condition, and the qa-validator gate.
 *
 * Reads the file line by line, relying on its two-space indentation: job ids at 2 spaces, job keys at 4, the
 * reusable workflow inputs and the matrix at 6, the matrix values at 8.
 */
class CiBuildWorkflow {
  /** Marker for a matrix fed by the QA_JOBS list, i.e. the general QA matrix generated from the registry. */
  static final String QA_JOBS_MATRIX = '<QA_JOBS>'
  static final List<String> QA_WORKFLOWS = ['ci-qa.yml', 'ci-h2.yml', 'ci-gitlab.yml', 'ci-fips-qa.yml', 'ci-ipv6-qa.yml']
  /** Reusable workflows that always run their tests against H2 and take no DB_VENDOR input. */
  static final List<String> H2_WORKFLOWS = ['ci-h2.yml', 'ci-gitlab.yml']
  static final String GATE_JOB = 'qa-validator'

  static class Job {
    String id
    String uses
    String condition
    List<String> categories = []
    List<String> databases = []
    /** Matrix exclusions, e.g. [DB_VENDOR: 'Oracle', QA_CATEGORY: 'CE2']. */
    List<Map<String, String>> excludes = []
    List<String> needs = []
    /** Matrix exclusion lines in a shape the reader does not understand, e.g. flow style; reported as violations. */
    List<String> unreadableExcludes = []
    /** Matrix include lines that set QA_CATEGORY or DB_VENDOR, which the reader does not add; reported as violations. */
    List<String> unreadableIncludes = []

    String workflow() {
      uses == null ? null : uses.substring(uses.lastIndexOf('/') + 1)
    }

    boolean isQa() {
      QA_WORKFLOWS.contains(workflow()) || !categories.isEmpty()
    }

    boolean isQaJobsMatrix() {
      categories == [QA_JOBS_MATRIX]
    }
  }

  Map<String, Job> jobs = [:]
  List<String> allowedSkips = []

  static CiBuildWorkflow parse(String text) {
    CiBuildWorkflow workflow = new CiBuildWorkflow()
    List<String> lines = text.readLines()
    int start = lines.findIndexOf { it == 'jobs:' }
    Job job = null
    List<String> body = []
    lines.drop(start + 1).each { String line ->
      Matcher header = line =~ /^  ([A-Za-z0-9_-]+):\s*$/
      if (header.matches()) {
        if (job != null) {
          workflow.readJob(job, body)
        }
        job = new Job(id: header.group(1))
        body = []
      } else if (job != null) {
        body << line
      }
    }
    if (job != null) {
      workflow.readJob(job, body)
    }
    workflow
  }

  private void readJob(Job job, List<String> body) {
    JobReader reader = new JobReader(job: job)
    body.findAll { !it.isBlank() && !it.trim().startsWith('#') }.each { reader.read(it) }
    if (reader.allowedSkips != null) {
      allowedSkips = reader.allowedSkips
    }
    job.categories = resolve(reader.with.QA_CATEGORY, reader.matrix, 'QA_CATEGORY')
    job.databases = resolve(reader.with.DB_VENDOR, reader.matrix, 'DB_VENDOR')*.toLowerCase()
    if (job.databases.isEmpty() && H2_WORKFLOWS.contains(job.workflow())) {
      job.databases = ['h2']
    }
    jobs[job.id] = job
  }

  /** Reads the lines of one job, remembering the job key (4 spaces) each deeper line belongs to. */
  static class JobReader {
    Job job
    Map<String, String> with = [:]
    Map<String, String> matrix = [:]
    List<String> allowedSkips
    private String section
    private boolean inExclude
    private boolean inInclude
    private Map<String, String> exclude
    /** Matrix key whose value is a block list ("KEY:" followed by "- item" lines). */
    private String listKey

    void read(String line) {
      int indent = line.length() - line.stripLeading().length()
      String trimmed = line.trim()
      if (indent == 4) {
        readJobKey(trimmed)
      } else if (section == 'needs' && trimmed.startsWith('- ')) {
        job.needs << trimmed.substring(2).trim()
      } else if (section == 'with' && indent == 6) {
        putKeyValue(with, trimmed =~ /^(\w+):\s*(.*)$/)
      } else if (section == 'strategy') {
        readStrategy(indent, trimmed)
      } else if (section == 'steps') {
        readStep(trimmed)
      }
    }

    private void readJobKey(String trimmed) {
      section = trimmed.replaceAll(/:.*$/, '')
      inExclude = false
      inInclude = false
      Matcher keyValue = trimmed =~ /^(if|uses|needs):\s*(.*)$/
      if (!keyValue.matches()) {
        return
      }
      String value = keyValue.group(2).trim()
      if (keyValue.group(1) == 'if') {
        job.condition = stripExpression(value)
      } else if (keyValue.group(1) == 'uses') {
        job.uses = value
      } else if (value) {
        job.needs = list(value)
      }
    }

    private void readStrategy(int indent, String trimmed) {
      if (indent == 8) {
        inExclude = trimmed == 'exclude:'
        inInclude = trimmed == 'include:'
        if (!inExclude && trimmed.startsWith('exclude:')) {
          // An inline exclusion ("exclude: [ ... ]") would otherwise be read as a matrix value and silently ignored
          job.unreadableExcludes << trimmed
          return
        }
        if (!inInclude && trimmed.startsWith('include:')) {
          readIncludeLine(trimmed)
          return
        }
        Matcher blockList = trimmed =~ /^(\w+):$/
        listKey = !inExclude && !inInclude && blockList.matches() ? blockList.group(1) : null
        if (!inExclude && !inInclude && listKey == null) {
          putKeyValue(matrix, trimmed =~ /^(\w+):\s*(.+)$/)
        }
      } else if (inExclude && indent > 8) {
        readExcludeEntry(trimmed)
      } else if (inInclude && indent > 8) {
        readIncludeLine(trimmed)
      } else if (listKey != null && indent > 8 && trimmed.startsWith('- ')) {
        List<String> items = matrix.containsKey(listKey) ? list(matrix[listKey]) : []
        matrix[listKey] = '[' + (items + trimmed.substring(2).trim()).join(', ') + ']'
      }
    }

    private void readExcludeEntry(String trimmed) {
      Matcher entry = trimmed =~ /^(-\s+)?(\w+):\s*(\S+)$/
      if (!entry.matches()) {
        // E.g. flow style "- { DB_VENDOR: Oracle, QA_CATEGORY: X }": ignoring it would count a database CI never runs
        job.unreadableExcludes << trimmed
        return
      }
      if (entry.group(1) != null) {
        exclude = [:]
        job.excludes << exclude
      }
      exclude[entry.group(2)] = entry.group(3)
    }

    /**
     * An include can add a category or a database to the job, which the check would not see. Includes that only add
     * other values to existing combinations (e.g. the Bitbucket versions) are fine.
     */
    private void readIncludeLine(String trimmed) {
      if (trimmed =~ /\b(QA_CATEGORY|DB_VENDOR)\s*:/) {
        job.unreadableIncludes << trimmed
      }
    }

    private void readStep(String trimmed) {
      Matcher skips = trimmed =~ /^allowed-skips:\s*'([^']*)'$/
      if (skips.matches()) {
        allowedSkips = skips.group(1).split(',')*.trim().findAll { it }
      }
    }

    private static void putKeyValue(Map<String, String> map, Matcher keyValue) {
      if (keyValue.matches()) {
        map[keyValue.group(1)] = keyValue.group(2).trim()
      }
    }
  }

  private static List<String> resolve(String value, Map<String, String> matrix, String key) {
    if (value == null) {
      return []
    }
    if (value == "\${{ matrix.$key }}".toString()) {
      value = matrix[key]
      if (value == null) {
        return []
      }
    }
    if (value.contains('needs.env-variables.outputs.QA_JOBS')) {
      return [QA_JOBS_MATRIX]
    }
    list(value)
  }

  protected static List<String> list(String value) {
    String v = value.trim()
    if (v.startsWith('[') && v.endsWith(']')) {
      return v.substring(1, v.length() - 1).split(',')*.trim().collect { unquote(it) }.findAll { it }
    }
    [unquote(v)]
  }

  private static String unquote(String value) {
    value.replaceAll(/^["']|["']$/, '')
  }

  protected static String stripExpression(String value) {
    Matcher m = value =~ /^\$\{\{\s*(.*?)\s*}}$/
    m.matches() ? m.group(1) : value
  }

  /**
   * The schedules a job condition runs on, or null when the condition is not one of the shapes the QA jobs use.
   * On nightly builds IS_FULL_QA_NEEDED and every IS_*_JOB_NEEDED are true (they run on the default branch).
   */
  static List<String> schedules(String condition) {
    if (condition == null) {
      return [QaRegistry.PR, QaRegistry.FULL_QA, QaRegistry.NIGHTLY]
    }
    String c = condition.trim()
    if (c == 'false') {
      return []
    }
    if (c == "inputs.CRON_TYPE == 'nightly'") {
      return [QaRegistry.NIGHTLY]
    }
    if (c == "needs.env-variables.outputs.IS_FULL_QA_NEEDED == 'true'") {
      return [QaRegistry.FULL_QA, QaRegistry.NIGHTLY]
    }
    if (c ==~ /needs\.env-variables\.outputs\.IS_[A-Z_]+_JOB_NEEDED == 'true'/) {
      return [QaRegistry.PR_PATHS, QaRegistry.FULL_QA, QaRegistry.NIGHTLY]
    }
    null
  }
}
