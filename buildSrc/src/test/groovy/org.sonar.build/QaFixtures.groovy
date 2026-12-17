package org.sonar.build

/**
 * The QA registry and ci-build.yml fixtures under src/test/resources/qa-registry-fixtures, which agree with each other.
 * Neither they nor the tests are under an org/sonar/build directory: .gitignore ignores every build/ directory.
 */
class QaFixtures {
  static String registryJson() {
    text('qa-registry.json')
  }

  static String ciBuildYaml() {
    text('ci-build.yml')
  }

  static QaRegistry registry() {
    QaRegistry.parse(registryJson())
  }

  static CiBuildWorkflow workflow() {
    CiBuildWorkflow.parse(ciBuildYaml())
  }

  /** ci-build.yml with one text replaced, failing when the text is not in the fixture so that a test cannot go stale. */
  static CiBuildWorkflow workflowReplacing(String text, String replacement) {
    CiBuildWorkflow.parse(replacing(ciBuildYaml(), text, replacement))
  }

  static String replacing(String content, String text, String replacement) {
    assert content.contains(text)
    content.replace(text, replacement)
  }

  private static String text(String name) {
    QaFixtures.getResource("/qa-registry-fixtures/$name").getText('UTF-8')
  }
}
