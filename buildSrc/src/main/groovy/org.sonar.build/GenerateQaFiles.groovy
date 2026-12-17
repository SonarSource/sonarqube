package org.sonar.build

import org.gradle.api.DefaultTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction

/**
 * Writes the CI files derived from the QA registry: the QA matrix lists, the category to Gradle task mapping of
 * run-qa.sh and the category to edition mapping of the QA cache. See {@link QaRegistry#generatedFiles}.
 */
abstract class GenerateQaFiles extends DefaultTask {
  @InputFile
  File registryFile
  @Internal
  File rootDir

  GenerateQaFiles() {
    group = 'build setup'
    description = "Generates the CI files derived from ${QaRegistry.PATH}."
    outputs.upToDateWhen { false }
  }

  @TaskAction
  void generate() {
    QaRegistry.parse(registryFile.getText('UTF-8')).generatedFiles().each { String path, String content ->
      File file = new File(rootDir, path)
      file.setText(content, 'UTF-8')
      if (path.endsWith('.sh')) {
        file.setExecutable(true, false)
      }
      logger.lifecycle("Generated $path")
    }
  }
}
